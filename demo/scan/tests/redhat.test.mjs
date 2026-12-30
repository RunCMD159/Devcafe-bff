// Red-Hat-Regel: ein Fund blockiert nur, wenn es für die installierte EL-Version einen neueren Fix gibt.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { befunde, bewerte } from '../auswertung.mjs';
import { vergleicheRpm } from '../rpm.mjs';

const bericht = (version, behoben, { name = 'glibc', ecosystem = 'Red Hat' } = {}) => ({
  results: [{
    source: { path: 'x', type: 'os' },
    packages: [{
      package: { name, version, ecosystem },
      groups: [{ ids: ['RHSA-1'], max_severity: '8.1' }],
      vulnerabilities: [{
        id: 'RHSA-1',
        affected: behoben.map((fixed) => ({
          package: { name, ecosystem: ecosystem === 'Red Hat' ? 'Red Hat:enterprise_linux:9::baseos' : ecosystem },
          ranges: [{ type: 'ECOSYSTEM', events: fixed === null ? [{ introduced: '0' }] : [{ introduced: '0' }, { fixed }] }],
        })),
      }],
    }],
  }],
});
function einordnung(...args) {
  const e = bewerte(befunde(bericht(...args), 'q'), []);
  if (e.blockierend.length) return 'blockiert';
  return e.andereRedHat.length ? 'andere' : 'niedrig';
}

test('NFR-017: neuerer Fix derselben EL-Version blockiert', () => {
  assert.equal(einordnung('2.34-290.el9_9.2', ['0:2.34-290.el9_9.3']), 'blockiert');
  assert.equal(einordnung('3.124.0-7.el9_8', ['0:3.124.0-8.el9_8'], { name: 'nss' }), 'blockiert');
  assert.equal(einordnung('3.124.0-7.el9_8', ['0:3.124.0-8.el10_2', '0:3.124.0-8.el9_8'], { name: 'nss' }), 'blockiert');
});

test('NFR-017: Fix nur in einem anderen Red-Hat-Stand wird gelistet statt blockiert', () => {
  assert.equal(einordnung('2.34-290.el9_9.3', ['0:2.39-147.el10_3.3']), 'andere');
  assert.equal(einordnung('2.34-290.el9_9.3', ['0:2.28-251.el8_10', '0:2.42-11.1.hum1']), 'andere');
  assert.equal(einordnung('1:21.0.13.1.2-1.2.el9', ['1:21.0.13.1.2-1.2.el10'], { name: 'java-21-openjdk-headless' }), 'andere');
});

test('NFR-017: Fix derselben EL-Version, der nicht neuer ist, blockiert nicht', () => {
  assert.equal(einordnung('2.34-290.el9_9.3', ['0:2.34-290.el9_9.3', '0:2.39-147.el10_3']), 'andere');
  assert.equal(einordnung('2.34-290.el9_9.3', ['0:2.34-290.el9_8.9']), 'andere');
});

test('NFR-017: unklare Red-Hat-Angaben blockieren', () => {
  assert.equal(einordnung('2.34-290', ['0:2.39-147.el10_3']), 'blockiert', 'installiert ohne el');
  assert.equal(einordnung('2.34-290.el9', []), 'blockiert', 'keine Fix-Version');
  assert.equal(einordnung('2.34-290.el9', ['0:2.39-147.el10_3', null]), 'blockiert', 'ein Stand ohne Fix');
  assert.equal(einordnung('2.34-290.el9', ['0:2.39-147']), 'blockiert', 'Fix ohne Stand');
  assert.equal(einordnung('2.34-290.el9', ['unsinn']), 'blockiert');
  assert.equal(einordnung('unsinn.el9', ['0:2.39-147.el10_3']), 'blockiert');
});

test('NFR-017: die Regel gilt nur für Red Hat', () => {
  assert.equal(einordnung('2.34-290.el9_9.3', ['0:2.39-147.el10_3'], { ecosystem: 'AlmaLinux:9' }), 'blockiert');
});

test('NFR-017: aufgezeichnete Funde aus dem Keycloak-Image', () => {
  const roh = JSON.parse(readFileSync(new URL('../testdaten/osv-keycloak-redhat.json', import.meta.url)));
  const e = bewerte(befunde(roh, 'kc'), []);
  const kurz = (liste) => liste.map((b) => `${b.paket} ${b.ids[0]}`).sort();
  assert.deepEqual(kurz(e.blockierend), ['nss RHSA-2026:121541']);
  assert.deepEqual(kurz(e.andereRedHat), [
    'glibc RHSA-2026:116484', 'glibc RHSA-2026:7316',
    'java-21-openjdk-headless RHSA-2026:100568', 'nss RHSA-2026:121554',
  ]);
  assert.ok(e.blockierend[0].behoben.includes('0:3.124.0-8.el9_8'));
});

test('NFR-017: RPM-Versionsvergleich', () => {
  for (const [a, b, soll] of [
    ['2.34-290.el9_9.2', '2.34-290.el9_9.3', -1], ['2.34-290.el9_9.10', '2.34-290.el9_9.9', 1],
    ['0:1.0-1.el9', '1.0-1.el9', 0], ['1:1.0-1.el9', '2.0-1.el9', 1], ['10.40-7', '9.99-7', 1],
    ['1.0010-1', '1.10-1', 0], ['1.0a-1', '1.0-1', 1], ['1.0~rc1-1', '1.0-1', -1],
    ['1.0^git1-1', '1.0-1', 1], ['1.0^git1-1', '1.0.1-1', -1], ['1.a-1', '1.1-1', -1], ['2.0-1', '2.0.1-1', -1],
  ]) {
    assert.equal(vergleicheRpm(a, b), soll, `${a} gegen ${b}`);
    assert.equal(vergleicheRpm(b, a), soll ? -soll : 0, `${b} gegen ${a}`);
  }
  assert.equal(vergleicheRpm('unsinn', '1-1'), null);
});

test('NFR-017: Funde nur im Basis-Image sind Information, Funde im fertigen Image blockieren', async () => {
  const { nurImBasisImage } = await import('../auswertung.mjs');
  const b = (paket, quelle) => ({ paket, version: '1', ids: ['X'], quelle });
  assert.deepEqual(nurImBasisImage([b('weg', 'basis'), b('bleibt', 'basis')], [b('bleibt', 'final')]), [b('weg', 'basis')]);
});
