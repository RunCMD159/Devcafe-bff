// Red Hat rule: a finding only blocks if there is a newer fix for the installed EL version.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { findings, rate } from '../evaluation.mjs';
import { compareRpm } from '../rpm.mjs';

const report = (version, fixedIn, { name = 'glibc', ecosystem = 'Red Hat' } = {}) => ({
  results: [{
    source: { path: 'x', type: 'os' },
    packages: [{
      package: { name, version, ecosystem },
      groups: [{ ids: ['RHSA-1'], max_severity: '8.1' }],
      vulnerabilities: [{
        id: 'RHSA-1',
        affected: fixedIn.map((fixed) => ({
          package: { name, ecosystem: ecosystem === 'Red Hat' ? 'Red Hat:enterprise_linux:9::baseos' : ecosystem },
          ranges: [{ type: 'ECOSYSTEM', events: fixed === null ? [{ introduced: '0' }] : [{ introduced: '0' }, { fixed }] }],
        })),
      }],
    }],
  }],
});
function classify(...args) {
  const e = rate(findings(report(...args), 'q'), []);
  if (e.blocking.length) return 'blocked';
  return e.otherRedHat.length ? 'other' : 'low';
}

test('NFR-017: a newer fix of the same EL version blocks', () => {
  assert.equal(classify('2.34-290.el9_9.2', ['0:2.34-290.el9_9.3']), 'blocked');
  assert.equal(classify('3.124.0-7.el9_8', ['0:3.124.0-8.el9_8'], { name: 'nss' }), 'blocked');
  assert.equal(classify('3.124.0-7.el9_8', ['0:3.124.0-8.el10_2', '0:3.124.0-8.el9_8'], { name: 'nss' }), 'blocked');
});

test('NFR-017: a fix only in another Red Hat stream is listed instead of blocking', () => {
  assert.equal(classify('2.34-290.el9_9.3', ['0:2.39-147.el10_3.3']), 'other');
  assert.equal(classify('2.34-290.el9_9.3', ['0:2.28-251.el8_10', '0:2.42-11.1.hum1']), 'other');
  assert.equal(classify('1:21.0.13.1.2-1.2.el9', ['1:21.0.13.1.2-1.2.el10'], { name: 'java-21-openjdk-headless' }), 'other');
});

test('NFR-017: a fix of the same EL version that is not newer does not block', () => {
  assert.equal(classify('2.34-290.el9_9.3', ['0:2.34-290.el9_9.3', '0:2.39-147.el10_3']), 'other');
  assert.equal(classify('2.34-290.el9_9.3', ['0:2.34-290.el9_8.9']), 'other');
});

test('NFR-017: unclear Red Hat information blocks', () => {
  assert.equal(classify('2.34-290', ['0:2.39-147.el10_3']), 'blocked', 'installed without el');
  assert.equal(classify('2.34-290.el9', []), 'blocked', 'no fix version');
  assert.equal(classify('2.34-290.el9', ['0:2.39-147.el10_3', null]), 'blocked', 'one stream without fix');
  assert.equal(classify('2.34-290.el9', ['0:2.39-147']), 'blocked', 'fix without stream');
  assert.equal(classify('2.34-290.el9', ['nonsense']), 'blocked');
  assert.equal(classify('nonsense.el9', ['0:2.39-147.el10_3']), 'blocked');
});

test('NFR-017: the rule only applies to Red Hat', () => {
  assert.equal(classify('2.34-290.el9_9.3', ['0:2.39-147.el10_3'], { ecosystem: 'AlmaLinux:9' }), 'blocked');
});

test('NFR-017: recorded findings from the Keycloak image', () => {
  const raw = JSON.parse(readFileSync(new URL('../test-data/osv-keycloak-redhat.json', import.meta.url)));
  const e = rate(findings(raw, 'kc'), []);
  const short = (list) => list.map((b) => `${b.package} ${b.ids[0]}`).sort();
  assert.deepEqual(short(e.blocking), ['nss RHSA-2026:121541']);
  assert.deepEqual(short(e.otherRedHat), [
    'glibc RHSA-2026:116484', 'glibc RHSA-2026:7316',
    'java-21-openjdk-headless RHSA-2026:100568', 'nss RHSA-2026:121554',
  ]);
  assert.ok(e.blocking[0].fixed.includes('0:3.124.0-8.el9_8'));
});

test('NFR-017: RPM version comparison', () => {
  for (const [a, b, expected] of [
    ['2.34-290.el9_9.2', '2.34-290.el9_9.3', -1], ['2.34-290.el9_9.10', '2.34-290.el9_9.9', 1],
    ['0:1.0-1.el9', '1.0-1.el9', 0], ['1:1.0-1.el9', '2.0-1.el9', 1], ['10.40-7', '9.99-7', 1],
    ['1.0010-1', '1.10-1', 0], ['1.0a-1', '1.0-1', 1], ['1.0~rc1-1', '1.0-1', -1],
    ['1.0^git1-1', '1.0-1', 1], ['1.0^git1-1', '1.0.1-1', -1], ['1.a-1', '1.1-1', -1], ['2.0-1', '2.0.1-1', -1],
  ]) {
    assert.equal(compareRpm(a, b), expected, `${a} against ${b}`);
    assert.equal(compareRpm(b, a), expected ? -expected : 0, `${b} against ${a}`);
  }
  assert.equal(compareRpm('nonsense', '1-1'), null);
});

test('NFR-017: findings only in the base image are information, findings in the final image block', async () => {
  const { onlyInBaseImage } = await import('../evaluation.mjs');
  const b = (pkg, source) => ({ package: pkg, version: '1', ids: ['X'], source });
  assert.deepEqual(onlyInBaseImage([b('gone', 'base'), b('stays', 'base')], [b('stays', 'final')]), [b('gone', 'base')]);
});
