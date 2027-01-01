// Starts the scanners in containers. Inputs read-only only, no Docker socket, never automatic pulling.
import { execFile, execFileSync, spawn } from 'node:child_process';
import { copyFileSync, lstatSync, mkdirSync, mkdtempSync, readlinkSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { checkGitleaks, checkScannerRun } from './evaluation.mjs';

export const OSV_IMAGE = 'ghcr.io/google/osv-scanner:v2.8.0@sha256:ac5adadd5ad1bedcb2b09b68f7955084237754dbcc2cb77220fdb05d3d71cb7e';
export const GITLEAKS_IMAGE = 'ghcr.io/gitleaks/gitleaks:v8.30.1@sha256:c00b6bd0aeb3071cbcb79009cb16a60dd9e0a7c60e2be9ab65d25e6bc8abbb7f';
const TIMEOUT_MS = 5 * 60 * 1000;

const containers = new Set();
const directories = new Set();
const tags = new Set();
let counter = 0;

function cleanUp() {
  for (const name of containers) {
    try {
      execFileSync('docker', ['kill', name], { stdio: 'ignore' });
    } catch { /* already finished */ }
  }
  for (const tag of tags) {
    try {
      execFileSync('docker', ['image', 'rm', tag], { stdio: 'ignore' });
    } catch { /* not built yet */ }
  }
  for (const path of directories) rmSync(path, { recursive: true, force: true });
}
for (const signal of ['SIGINT', 'SIGTERM']) {
  process.once(signal, () => {
    cleanUp();
    process.exit(130);
  });
}

async function withDirectory(work) {
  const path = mkdtempSync(join(tmpdir(), 'devcafe-scan-'));
  directories.add(path);
  try {
    return await work(path);
  } finally {
    rmSync(path, { recursive: true, force: true });
    directories.delete(path);
  }
}

export function start(command, args, options = {}) {
  return new Promise((done) => {
    const child = spawn(command, args, { stdio: ['ignore', 'pipe', 'pipe'], ...options });
    const out = [];
    const errors = [];
    child.stdout.on('data', (d) => out.push(d));
    child.stderr.on('data', (d) => errors.push(d));
    const finish = (code) => done({ code, stdout: Buffer.concat(out).toString(), stderr: Buffer.concat(errors).toString() });
    child.on('error', (e) => {
      errors.push(Buffer.from(e.message));
      finish(null);
    });
    child.on('close', finish);
  });
}

async function inContainer(dockerArgs, image, args) {
  const name = `devcafe-scan-${process.pid}-${++counter}`;
  containers.add(name);
  const user = process.getuid ? ['--user', `${process.getuid()}:${process.getgid()}`] : [];
  const timer = setTimeout(() => execFile('docker', ['kill', name], () => {}), TIMEOUT_MS);
  try {
    return await start('docker', ['run', '--rm', '--pull', 'never', '--name', name, ...user, ...dockerArgs, image, ...args]);
  } finally {
    clearTimeout(timer);
    containers.delete(name);
  }
}

const tail = (text, lines = 5) => text.trim().split('\n').slice(-lines).join('\n');

function withOutput(result, stderr) {
  if (result.errors.length) result.errors.push(tail(stderr));
  return result;
}

// Empty configuration: otherwise an osv-scanner.toml next to a source could hide findings.
// Exceptions only exist in exceptions.json.
async function osv(mounts, args, expected) {
  return withDirectory(async (tmp) => {
    const config = join(tmp, 'osv-scanner.toml');
    writeFileSync(config, '');
    const run = await inContainer(
      ['-v', `${config}:/config/osv-scanner.toml:ro`, ...mounts],
      OSV_IMAGE,
      ['scan', ...args, '--config', '/config/osv-scanner.toml', '--no-resolve', '--all-packages', '--all-vulns', '--format', 'json'],
    );
    return withOutput(checkScannerRun({ ...run, expected }), run.stderr);
  });
}

export function checkSources(root, sources) {
  return osv(
    sources.flatMap((q) => ['-v', `${join(root, q)}:/input/${q}:ro`]),
    ['source', ...sources.flatMap((q) => ['-L', `/input/${q}`])],
    sources.map((q) => `/input/${q}`),
  );
}

// Returns an error result if the image is missing, otherwise null.
async function missingLocally(ref) {
  const inspected = await start('docker', ['image', 'inspect', '--format', '{{.Id}}', ref]);
  if (inspected.code === 0) return null;
  return { errors: [`Image not present locally: ${ref}\nPull (docker pull) or build it yourself; the scan downloads nothing.`, tail(inspected.stderr)] };
}

// Builds a Dockerfile that no Compose service builds and checks the result. --pull=false alone would still pull
// missing images, therefore the local check first.
export async function checkDockerfile(root, { file, context, required }) {
  for (const ref of required) {
    const missing = await missingLocally(ref);
    if (missing) return missing;
  }
  const name = file.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');
  const tag = `devcafe-scan/${name}:run-${process.pid}`;
  tags.add(tag);
  try {
    const build = await start(
      'docker',
      ['build', '--pull=false', '--load', '--progress=plain', '-f', join(root, file), '-t', tag, join(root, context)],
      { timeout: TIMEOUT_MS },
    );
    if (build.code !== 0) return { errors: [`Building ${file} failed:`, tail(build.stdout + build.stderr, 40)] };
    return await checkImage(tag);
  } finally {
    await start('docker', ['image', 'rm', tag]);
    tags.delete(tag);
  }
}

export async function checkImage(ref) {
  const missing = await missingLocally(ref);
  if (missing) return missing;
  return withDirectory(async (tmp) => {
    const archive = join(tmp, 'image.tar');
    const saved = await start('docker', ['save', '-o', archive, ref]);
    if (saved.code !== 0) return { errors: [`docker save failed: ${ref}`, tail(saved.stderr)] };
    // baseimage would send layer checksums to deps.dev; only package names and versions to osv.dev are allowed.
    // The --archive argument comes last.
    return osv(['-v', `${archive}:/input/image.tar:ro`], ['image', '--x-disable-plugins', 'baseimage', '--archive', '/input/image.tar'], null);
  });
}

const git = (root, ...args) => execFileSync('git', ['-C', root, ...args], { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 });

async function gitleaks(mounts, command, kind) {
  const run = await inContainer(
    ['--network', 'none', ...mounts],
    GITLEAKS_IMAGE,
    [...command, '--redact', '--no-banner', '--no-color', '--report-format', 'json', '--report-path', '/dev/stdout'],
  );
  return withOutput(checkGitleaks({ ...run, kind }), run.stderr);
}

// In a worktree .git is a file that points out of the directory. Therefore mount both places read-only under their
// real path so that the reference resolves inside the container.
export function checkHistory(root) {
  const [top, common] = git(root, 'rev-parse', '--path-format=absolute', '--show-toplevel', '--git-common-dir').trim().split('\n');
  return gitleaks(
    ['-v', `${top}:${top}:ro`, '-v', `${common}:${common}:ro`,
      '-e', 'GIT_CONFIG_COUNT=1', '-e', 'GIT_CONFIG_KEY_0=safe.directory', '-e', `GIT_CONFIG_VALUE_0=${top}`],
    ['git', top],
    'history',
  );
}

// Current state of all versioned and not yet ignored files; ignored ones (demo/.local/) stay out.
export function checkWorkingTree(root) {
  return withDirectory(async (tmp) => {
    for (const file of git(root, 'ls-files', '-z', '--cached', '--others', '--exclude-standard').split('\0').filter(Boolean)) {
      const source = join(root, file);
      const stats = lstatSync(source, { throwIfNoEntry: false });
      // Skip deleted files and foreign repositories (directory entries).
      if (!stats || stats.isDirectory()) continue;
      mkdirSync(dirname(join(tmp, file)), { recursive: true });
      if (stats.isSymbolicLink()) writeFileSync(join(tmp, file), readlinkSync(source));
      else copyFileSync(source, join(tmp, file));
    }
    return gitleaks(['-v', `${tmp}:/scan:ro`], ['dir', '/scan'], 'tree');
  });
}
