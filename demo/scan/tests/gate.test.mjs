// Behaviour of demo/gate.sh in a mock project, without Maven, pnpm and Docker.
import test from 'node:test';
import assert from 'node:assert/strict';
import { chmodSync, copyFileSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { tmpdir } from 'node:os';
import { delimiter, join } from 'node:path';

function gate(t, args, { client = false, e2e = false, mvn = 0 } = {}) {
  const root = mkdtempSync(join(tmpdir(), 'gate-'));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  for (const directory of ['demo/scan', 'bin']) mkdirSync(join(root, directory), { recursive: true });
  copyFileSync(new URL('../../gate.sh', import.meta.url), join(root, 'demo/gate.sh'));
  const log = join(root, 'calls');
  writeFileSync(log, '');
  const script = (path, text) => { writeFileSync(join(root, path), text); chmodSync(join(root, path), 0o755); };
  script('mvnw', `#!/bin/sh\necho "mvnw $*" >> "${log}"\nexit ${mvn}\n`);
  script('bin/pnpm', `#!/bin/sh\necho "pnpm $*" >> "${log}"\n`);
  writeFileSync(join(root, 'demo/scan/scan.mjs'),
    `import { appendFileSync } from 'node:fs'; appendFileSync(${JSON.stringify(log)}, 'scan\\n');`);
  for (const [present, directory] of [[client, 'client'], [e2e, 'demo/e2e']]) {
    if (!present) continue;
    mkdirSync(join(root, directory), { recursive: true });
    writeFileSync(join(root, directory, 'package.json'), '{}');
  }
  const run = spawnSync('bash', [join(root, 'demo/gate.sh'), ...args], {
    encoding: 'utf8', env: { ...process.env, PATH: `${join(root, 'bin')}${delimiter}${process.env.PATH}` },
  });
  return { code: run.status, text: run.stdout + run.stderr, calls: readFileSync(log, 'utf8').trim().split('\n').filter(Boolean) };
}

test('NFR-017: an unknown part shows the usage and starts nothing', (t) => {
  const r = gate(t, ['java', 'nonsense']);
  assert.equal(r.code, 2);
  assert.match(r.text, /Usage:/);
  assert.deepEqual(r.calls, []);
});

test('NFR-017: without arguments java, client, scan; missing parts are visible and never passed', (t) => {
  const r = gate(t, []);
  assert.equal(r.code, 0, r.text);
  assert.match(r.text, /client\s+not present/);
  assert.doesNotMatch(r.text, /client\s+passed/);
  assert.match(r.text, /NOT everything checked/);
  assert.doesNotMatch(r.text, /All parts passed/);
  assert.deepEqual(r.calls, ['mvnw -B verify', 'scan']);
});

test('NFR-017: an explicitly requested missing part fails', (t) => {
  for (const teil of ['client', 'e2e']) {
    const r = gate(t, [teil]);
    assert.equal(r.code, 1, r.text);
    assert.match(r.text, new RegExp(`${teil}\\s+not present`));
  }
});

test('NFR-017: after a failure the remaining parts still run', (t) => {
  const r = gate(t, [], { client: true, mvn: 1 });
  assert.equal(r.code, 1);
  assert.match(r.text, /java\s+FAILED/);
  assert.match(r.text, /client\s+passed/);
  assert.deepEqual(r.calls, ['mvnw -B verify', 'pnpm -C client gate', 'scan']);
});

test('NFR-017: scan runs after java and client, every part only once', (t) => {
  const r = gate(t, ['scan', 'e2e', 'java', 'java'], { e2e: true });
  assert.equal(r.code, 0, r.text);
  assert.deepEqual(r.calls, ['mvnw -B verify', 'scan', 'pnpm -C demo/e2e gate']);
});
