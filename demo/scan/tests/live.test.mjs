// Tests against the real scanner images. Need Docker, the first one additionally access to api.osv.dev.
import test from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { generateKeyPairSync } from 'node:crypto';
import { copyFileSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { findings, rate } from '../evaluation.mjs';
import { GITLEAKS_IMAGE, checkWorkingTree, checkDockerfile, checkSources, checkHistory } from '../runner.mjs';

function directory(t) {
  const path = mkdtempSync(join(tmpdir(), 'live-'));
  t.after(() => rmSync(path, { recursive: true, force: true }));
  return path;
}

test('NFR-017: the real scanner finds Log4Shell and the scan fails', async (t) => {
  const root = directory(t);
  copyFileSync(fileURLToPath(new URL('../test-data/log4j-vulnerable.sbom.testfixture', import.meta.url)), join(root, 'bom.json'));
  const run = await checkSources(root, ['bom.json']);
  assert.deepEqual(run.errors, []);
  const { blocking } = rate(findings(run.json, 'sbom'), []);
  assert.ok(blocking.some((b) => b.ids.includes('CVE-2021-44228')));
});

test('NFR-012: Gitleaks finds keys in the history and in not yet committed files, also in a worktree', async (t) => {
  const base = directory(t);
  const main = join(base, 'main');
  const branch = join(base, 'branch');
  const git = (...args) => execFileSync('git', ['-c', 'user.name=t', '-c', 'user.email=t@example.com', '-c', 'commit.gpgsign=false',
    '-c', 'core.hooksPath=/dev/null', ...args], { stdio: 'pipe' });
  // Generated at runtime so that there is never a key in the repository.
  const privateKey = () => generateKeyPairSync('rsa', { modulusLength: 2048 }).privateKey.export({ type: 'pkcs8', format: 'pem' });
  git('init', '-q', main);
  writeFileSync(join(main, 'committed.txt'), privateKey());
  git('-C', main, 'add', '.');
  git('-C', main, 'commit', '-qm', 'x');
  git('-C', main, 'worktree', 'add', '-q', branch);
  writeFileSync(join(branch, 'new.txt'), privateKey());

  const history = await checkHistory(branch);
  assert.match(history.errors.join(), /private-key.*committed\.txt/);
  const tree = await checkWorkingTree(branch);
  assert.match(tree.errors.join(), /private-key.*new\.txt/);
  assert.doesNotMatch(history.errors.join() + tree.errors.join(), /BEGIN/);
});

test('NFR-017: a build error makes the scan fail and shows the output', async (t) => {
  const root = directory(t);
  // The gate needs the Gitleaks image anyway, it has a shell and is present locally.
  const base = GITLEAKS_IMAGE;
  writeFileSync(join(root, 'Dockerfile'), `FROM ${base}\nRUN echo deliberately-broken && false\n`);
  const run = await checkDockerfile(root, { file: 'Dockerfile', context: '.', required: [base] });
  assert.match(run.errors.join(), /Building/);
  assert.match(run.errors.join(), /deliberately-broken/);
});

test('NFR-017: a missing base image is reported, not pulled', async (t) => {
  const missing = `nginx@sha256:${'0'.repeat(64)}`;
  const run = await checkDockerfile(directory(t), { file: 'Dockerfile', context: '.', required: [missing] });
  assert.match(run.errors.join(), /not present locally/);
});
