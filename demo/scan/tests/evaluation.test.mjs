// Offline tests of the evaluation on recorded outputs of the scanner.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import {
  findings, rate, checkExceptions, checkGitleaks, checkScannerRun,
} from '../evaluation.mjs';

const data = (name) => JSON.parse(readFileSync(new URL(`../test-data/${name}`, import.meta.url)));
const log4j = () => findings(data('osv-log4j.json'), 'sbom');
const TODAY = '2026-12-30';
const entry = (more = {}) => ({
  id: 'CVE-2021-44228', package: 'org.apache.logging.log4j:log4j-core',
  reason: 'test only', expires: '2027-01-31', ...more,
});

test('NFR-017: vulnerable SBOM (log4j-core 2.14.1) makes the evaluation fail', () => {
  const result = rate(log4j(), []);
  const shell = result.blocking.find((b) => b.ids.includes('CVE-2021-44228'));
  assert.equal(shell.score, 10);
  assert.equal(shell.package, 'org.apache.logging.log4j:log4j-core');
  assert.equal(shell.version, '2.14.1');
  assert.ok(shell.fixed.includes('2.15.0'), shell.fixed.join());
  assert.equal(result.blocking.length, 3);
  assert.equal(result.low.length, 5);
});

test('NFR-017: findings in the image are reported once per source package', () => {
  const result = rate(findings(data('osv-nginx-image.json'), 'nginx'), []);
  assert.deepEqual(result.blocking.map((b) => `${b.package} ${b.ids[0]} ${b.score}`).sort(), [
    'busybox ALPINE-CVE-2026-124747 7.5',
    'busybox ALPINE-CVE-2026-140044 8.7',
    'zlib ALPINE-CVE-2026-4738 9.4',
  ]);
});

const report = (group, vulnerability = {}) => ({
  results: [{
    source: { path: 'x', type: 'sbom' },
    packages: [{
      package: { name: 'p', version: '1', ecosystem: 'npm' },
      groups: group ? [group] : [],
      vulnerabilities: [{ id: 'X-1', affected: [], ...vulnerability }],
    }],
  }],
});
const blockedCount = (b, exceptions = []) => rate(findings(b, 'q'), exceptions).blocking.length;

test('NFR-017: the threshold is 7.0', () => {
  assert.equal(blockedCount(report({ ids: ['X-1'], max_severity: '7.0' })), 1);
  assert.equal(blockedCount(report({ ids: ['X-1'], max_severity: '6.9' })), 0);
});

test('NFR-017: level HIGH of the database blocks even with a smaller numeric value', () => {
  assert.equal(blockedCount(report({ ids: ['X-1'], max_severity: '6.9' }, { database_specific: { severity: 'HIGH' } })), 1);
});

test('NFR-017: a finding without rating blocks, except with a valid exception', () => {
  for (const group of [{ ids: ['X-1'], max_severity: '' }, { ids: ['X-1'] }, null]) {
    assert.equal(blockedCount(report(group)), 1);
  }
  assert.equal(blockedCount(report({ ids: ['X-1'] }), [entry({ id: 'X-1', package: 'p' })]), 0);
});

test('NFR-017: a valid exception only covers the id and package it names', () => {
  const { exceptions, errors } = checkExceptions(JSON.stringify([entry()]), TODAY);
  assert.deepEqual(errors, []);
  const result = rate(log4j(), exceptions);
  assert.equal(result.excepted.length, 1);
  assert.equal(result.blocking.length, 2);
  assert.equal(rate(log4j(), [entry({ package: 'other:package' })]).blocking.length, 3);
});

test('NFR-017: an exception applies up to and including the expiry date, after that it fails', () => {
  assert.deepEqual(checkExceptions(JSON.stringify([entry({ expires: TODAY })]), TODAY).errors, []);
  const expired = checkExceptions(JSON.stringify([entry({ expires: '2026-12-29' })]), TODAY);
  assert.match(expired.errors.join(), /expired on/);
  assert.deepEqual(expired.exceptions, []);
});

test('NFR-017: incomplete or unreadable exceptions fail', () => {
  for (const field of ['id', 'package', 'reason', 'expires']) {
    for (const value of [undefined, '', '  ']) {
      const p = checkExceptions(JSON.stringify([entry({ [field]: value })]), TODAY);
      assert.match(p.errors.join(), new RegExp(`missing ${field}`));
      assert.deepEqual(p.exceptions, []);
    }
  }
  for (const text of ['', '{}', '[1]', 'no json', JSON.stringify([entry({ expires: '2027-02-31' })]),
    JSON.stringify([entry({ expires: 'never' })]), JSON.stringify([entry({ extra: 1 })])]) {
    assert.ok(checkExceptions(text, TODAY).errors.length > 0, text);
  }
});

test('NFR-017: the checked-in exception file is valid', () => {
  const text = readFileSync(new URL('../exceptions.json', import.meta.url), 'utf8');
  assert.deepEqual(checkExceptions(text, new Date().toISOString().slice(0, 10)).errors, []);
});

test('NFR-017: errors of the scanner never count as "0 findings"', () => {
  const good = JSON.stringify({ results: [{ source: { path: '/input/a' }, packages: [{ package: {} }] }] });
  const run = (more) => checkScannerRun({ code: 0, stdout: good, expected: ['/input/a'], ...more }).errors;
  assert.deepEqual(run({}), []);
  assert.deepEqual(run({ code: 1 }), []);
  assert.ok(run({ code: 127 }).length, 'network error');
  assert.ok(run({ code: 128 }).length, 'no packages');
  assert.ok(run({ code: null }).length, 'killed by signal');
  assert.ok(run({ stdout: '' }).length);
  assert.ok(run({ stdout: '{"results":[]}' }).length);
  assert.ok(run({ expected: ['/input/a', '/input/b'] }).length, 'source missing');
  assert.ok(run({ stdout: '{"results":[{"source":{"path":"/input/a"},"packages":[]}]}' }).length);
  assert.ok(run({ expected: null, stdout: '{"results":[]}' }).length, 'image without packages');
});

test('NFR-012: Gitleaks without checked content does not count as passed', () => {
  const ok = 'INF 27 commits scanned.\nINF scanned ~419637 bytes (419.64 KB) in 439ms\nINF no leaks found\n';
  assert.deepEqual(checkGitleaks({ code: 0, stdout: '[]', stderr: ok, kind: 'history' }).errors, []);
  const empty = 'ERR [git] fatal: not a git repository\nINF 0 commits scanned.\nINF scanned ~0 bytes (0) in 55ms\n';
  assert.ok(checkGitleaks({ code: 0, stdout: '[]', stderr: empty, kind: 'history' }).errors.length);
  assert.ok(checkGitleaks({ code: 0, stdout: '[]', stderr: 'INF scanned ~0 bytes (0) in 3ms', kind: 'tree' }).errors.length);
  assert.ok(checkGitleaks({ code: 0, stdout: '[]', stderr: `ERR x\n${ok}`, kind: 'history' }).errors.length);
  assert.ok(checkGitleaks({ code: 126, stdout: '', stderr: ok, kind: 'history' }).errors.length);
});

test('NFR-012: a secret finding is reported without the value', () => {
  const stdout = JSON.stringify([{ RuleID: 'private-key', File: 'a.txt', StartLine: 1, Secret: 'TOPSECRET', Match: 'TOPSECRET' }]);
  const { errors } = checkGitleaks({ code: 1, stdout, stderr: 'INF scanned ~5 bytes', kind: 'tree' });
  assert.match(errors.join(), /private-key.*a\.txt:1/);
  assert.doesNotMatch(errors.join(), /TOPSECRET/);
});
