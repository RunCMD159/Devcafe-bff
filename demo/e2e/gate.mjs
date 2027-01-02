// Gate of the browser tests: starts an own demo system with the token recorder, prepares a throwaway browser HOME that trusts the demo
// certificate authority, runs the tests and removes everything it started (T-036).
import { spawn, spawnSync } from 'node:child_process';
import { existsSync, mkdtempSync, rmSync } from 'node:fs';
import { createConnection } from 'node:net';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';

const here = import.meta.dirname;
const demo = resolve(here, '..');
const script = join(demo, 'demo.sh');
// Short lifetime so that tests can await a real expiry. demo.sh allows 15 seconds at least.
const TOKEN_SECONDS = '15';

const work = mkdtempSync(join(tmpdir(), 'devcafe-e2e-'));
let child;
let interrupted = false;
for (const signal of ['SIGINT', 'SIGTERM', 'SIGHUP']) {
  process.on(signal, () => {
    interrupted = true;
    child?.kill('SIGTERM');
  });
}

function run(command, args, env) {
  return new Promise((done) => {
    child = spawn(command, args, { cwd: here, env, stdio: 'inherit' });
    child.on('error', () => done(1));
    child.on('close', (code) => {
      child = undefined;
      done(code ?? 1);
    });
  });
}

function docker(...args) {
  const result = spawnSync('docker', args, { encoding: 'utf8' });
  if (result.status !== 0) throw new Error('docker is not usable');
  return result.stdout.trim();
}

const portInUse = () => new Promise((done) => {
  const socket = createConnection({ host: '127.0.0.1', port: 443 });
  socket.once('connect', () => { socket.destroy(); done(true); });
  socket.once('error', () => done(false));
});

// Keycloak gets a relay in front that remembers the issued tokens for the token search (see token-recorder.compose.yaml).
async function addTokenRecorder(project, env) {
  const rootless = /rootless/.test(docker('info', '--format', '{{.SecurityOptions}}'));
  const compose = {
    ...env,
    DEMO_MATERIAL: join(env.DEMO_LOCAL_DIR, 'material'),
    // As demo.sh does: the user who owns the files, root in a rootless Docker.
    DEMO_UID: String(rootless ? 0 : process.getuid()),
    DEMO_GID: String(rootless ? 0 : process.getgid()),
  };
  return run('docker', ['compose', '-p', project, '-f', join(demo, 'compose.yaml'), '-f', join(here, 'token-recorder.compose.yaml'),
    'up', '--detach', '--no-deps', '--wait', '--wait-timeout', '180', 'keycloak', 'token-recorder'], compose);
}

async function main() {
  let started = false;
  let env = { ...process.env, DEMO_ACCESS_TOKEN_SECONDS: TOKEN_SECONDS };
  delete env.DEMO_TEST_MODE;
  try {
    if (await portInUse()) throw new Error('Port 443 on 127.0.0.1 is in use. Stop a running demo with demo/demo.sh stop.');
    // Own project name and own throwaway material: demo/.local of the machine stays untouched.
    const project = `devcafe-e2e-${process.pid}`;
    const local = join(work, 'local');
    env = { ...env, COMPOSE_PROJECT_NAME: project, DEMO_LOCAL_DIR: local };
    if ((await run('bash', [script, 'setup'], env)) !== 0) return 1;
    if (interrupted) return 130;
    started = true;
    if ((await run('bash', [script, 'start', '--skip-host-check'], env)) !== 0) return 1;
    if ((await addTokenRecorder(project, env)) !== 0) return 1;

    const material = join(local, 'material');
    if (!existsSync(join(material, 'ca.crt'))) throw new Error('Certificate of the demo not found.');

    // Chromium reads additional trust anchors from $HOME/.pki/nssdb, Firefox gets a copy of this database in each
    // temporary profile. One HOME trusts the demo, the other one nothing.
    const home = join(work, 'home');
    const trust = spawnSync('python3', ['-I', join(here, 'trust-ca.py'), join(home, '.pki', 'nssdb'),
      join(material, 'ca.crt')], { stdio: 'inherit' });
    if (trust.status !== 0) throw new Error('Could not create the certificate database for the browsers.');

    if (interrupted) return 130;
    return await run(process.execPath, [join(here, 'node_modules', '@playwright', 'test', 'cli.js'), 'test',
      // Optional Playwright filters while developing, such as --project=firefox -g "Step".
      ...process.argv.slice(2)], {
      ...env,
      E2E_HOME: home,
      E2E_UNTRUSTED_HOME: join(work, 'untrusted-home'),
      E2E_MATERIAL: material,
      E2E_PROJECT: project,
    });
  } catch (error) {
    console.error(`e2e: ${error.message}`);
    return 1;
  } finally {
    if (started && (await run('bash', [script, 'stop'], env)) !== 0) {
      console.error('e2e: stopping the demo failed.');
      process.exitCode = 1;
    }
    rmSync(work, { recursive: true, force: true });
  }
}

const status = await main();
process.exitCode ||= interrupted ? 130 : status;
