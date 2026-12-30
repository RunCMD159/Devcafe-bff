// Offline-Tests der Auswertung auf aufgezeichneten Ausgaben des Scanners.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import {
  befunde, bewerte, pruefeAusnahmen, pruefeGitleaks, pruefeScannerLauf,
} from '../auswertung.mjs';

const daten = (name) => JSON.parse(readFileSync(new URL(`../testdaten/${name}`, import.meta.url)));
const log4j = () => befunde(daten('osv-log4j.json'), 'sbom');
const HEUTE = '2026-12-30';
const eintrag = (mehr = {}) => ({
  id: 'CVE-2021-44228', paket: 'org.apache.logging.log4j:log4j-core',
  grund: 'nur Test', ablauf: '2027-01-31', ...mehr,
});

test('NFR-017: verwundbare SBOM (log4j-core 2.14.1) lässt die Bewertung scheitern', () => {
  const ergebnis = bewerte(log4j(), []);
  const shell = ergebnis.blockierend.find((b) => b.ids.includes('CVE-2021-44228'));
  assert.equal(shell.score, 10);
  assert.equal(shell.paket, 'org.apache.logging.log4j:log4j-core');
  assert.equal(shell.version, '2.14.1');
  assert.ok(shell.behoben.includes('2.15.0'), shell.behoben.join());
  assert.equal(ergebnis.blockierend.length, 3);
  assert.equal(ergebnis.niedrig.length, 5);
});

test('NFR-017: Funde im Image werden je Ursprungspaket einmal gemeldet', () => {
  const ergebnis = bewerte(befunde(daten('osv-nginx-image.json'), 'nginx'), []);
  assert.deepEqual(ergebnis.blockierend.map((b) => `${b.paket} ${b.ids[0]} ${b.score}`).sort(), [
    'busybox ALPINE-CVE-2026-124747 7.5',
    'busybox ALPINE-CVE-2026-140044 8.7',
    'zlib ALPINE-CVE-2026-4738 9.4',
  ]);
});

const bericht = (gruppe, schwachstelle = {}) => ({
  results: [{
    source: { path: 'x', type: 'sbom' },
    packages: [{
      package: { name: 'p', version: '1', ecosystem: 'npm' },
      groups: gruppe ? [gruppe] : [],
      vulnerabilities: [{ id: 'X-1', affected: [], ...schwachstelle }],
    }],
  }],
});
const blockiert = (b, ausnahmen = []) => bewerte(befunde(b, 'q'), ausnahmen).blockierend.length;

test('NFR-017: Schwelle liegt bei 7.0', () => {
  assert.equal(blockiert(bericht({ ids: ['X-1'], max_severity: '7.0' })), 1);
  assert.equal(blockiert(bericht({ ids: ['X-1'], max_severity: '6.9' })), 0);
});

test('NFR-017: Stufe HIGH der Datenbank blockiert auch bei kleinerem Zahlenwert', () => {
  assert.equal(blockiert(bericht({ ids: ['X-1'], max_severity: '6.9' }, { database_specific: { severity: 'HIGH' } })), 1);
});

test('NFR-017: Fund ohne Bewertung blockiert, außer mit gültiger Ausnahme', () => {
  for (const gruppe of [{ ids: ['X-1'], max_severity: '' }, { ids: ['X-1'] }, null]) {
    assert.equal(blockiert(bericht(gruppe)), 1);
  }
  assert.equal(blockiert(bericht({ ids: ['X-1'] }), [eintrag({ id: 'X-1', paket: 'p' })]), 0);
});

test('NFR-017: gültige Ausnahme deckt nur Kennung und Paket ab, die sie nennt', () => {
  const { ausnahmen, fehler } = pruefeAusnahmen(JSON.stringify([eintrag()]), HEUTE);
  assert.deepEqual(fehler, []);
  const ergebnis = bewerte(log4j(), ausnahmen);
  assert.equal(ergebnis.ausgenommen.length, 1);
  assert.equal(ergebnis.blockierend.length, 2);
  assert.equal(bewerte(log4j(), [eintrag({ paket: 'anderes:paket' })]).blockierend.length, 3);
});

test('NFR-017: Ausnahme gilt bis einschließlich Ablaufdatum, danach schlägt sie fehl', () => {
  assert.deepEqual(pruefeAusnahmen(JSON.stringify([eintrag({ ablauf: HEUTE })]), HEUTE).fehler, []);
  const abgelaufen = pruefeAusnahmen(JSON.stringify([eintrag({ ablauf: '2026-12-29' })]), HEUTE);
  assert.match(abgelaufen.fehler.join(), /abgelaufen/);
  assert.deepEqual(abgelaufen.ausnahmen, []);
});

test('NFR-017: unvollständige oder unlesbare Ausnahmen schlagen fehl', () => {
  for (const feld of ['id', 'paket', 'grund', 'ablauf']) {
    for (const wert of [undefined, '', '  ']) {
      const p = pruefeAusnahmen(JSON.stringify([eintrag({ [feld]: wert })]), HEUTE);
      assert.match(p.fehler.join(), new RegExp(feld));
      assert.deepEqual(p.ausnahmen, []);
    }
  }
  for (const text of ['', '{}', '[1]', 'kein json', JSON.stringify([eintrag({ ablauf: '2027-02-31' })]),
    JSON.stringify([eintrag({ ablauf: 'nie' })]), JSON.stringify([eintrag({ extra: 1 })])]) {
    assert.ok(pruefeAusnahmen(text, HEUTE).fehler.length > 0, text);
  }
});

test('NFR-017: die eingecheckte Ausnahmedatei ist gültig', () => {
  const text = readFileSync(new URL('../ausnahmen.json', import.meta.url), 'utf8');
  assert.deepEqual(pruefeAusnahmen(text, new Date().toISOString().slice(0, 10)).fehler, []);
});

test('NFR-017: Fehler des Scanners zählen nie als „0 Funde“', () => {
  const gut = JSON.stringify({ results: [{ source: { path: '/eingang/a' }, packages: [{ package: {} }] }] });
  const lauf = (mehr) => pruefeScannerLauf({ code: 0, stdout: gut, erwartet: ['/eingang/a'], ...mehr }).fehler;
  assert.deepEqual(lauf({}), []);
  assert.deepEqual(lauf({ code: 1 }), []);
  assert.ok(lauf({ code: 127 }).length, 'Netzfehler');
  assert.ok(lauf({ code: 128 }).length, 'keine Pakete');
  assert.ok(lauf({ code: null }).length, 'Abbruch durch Signal');
  assert.ok(lauf({ stdout: '' }).length);
  assert.ok(lauf({ stdout: '{"results":[]}' }).length);
  assert.ok(lauf({ erwartet: ['/eingang/a', '/eingang/b'] }).length, 'Quelle fehlt');
  assert.ok(lauf({ stdout: '{"results":[{"source":{"path":"/eingang/a"},"packages":[]}]}' }).length);
  assert.ok(lauf({ erwartet: null, stdout: '{"results":[]}' }).length, 'Image ohne Pakete');
});

test('NFR-012: Gitleaks ohne geprüften Inhalt gilt nicht als bestanden', () => {
  const ok = 'INF 27 commits scanned.\nINF scanned ~419637 bytes (419.64 KB) in 439ms\nINF no leaks found\n';
  assert.deepEqual(pruefeGitleaks({ code: 0, stdout: '[]', stderr: ok, art: 'verlauf' }).fehler, []);
  const leer = 'ERR [git] fatal: not a git repository\nINF 0 commits scanned.\nINF scanned ~0 bytes (0) in 55ms\n';
  assert.ok(pruefeGitleaks({ code: 0, stdout: '[]', stderr: leer, art: 'verlauf' }).fehler.length);
  assert.ok(pruefeGitleaks({ code: 0, stdout: '[]', stderr: 'INF scanned ~0 bytes (0) in 3ms', art: 'baum' }).fehler.length);
  assert.ok(pruefeGitleaks({ code: 0, stdout: '[]', stderr: `ERR x\n${ok}`, art: 'verlauf' }).fehler.length);
  assert.ok(pruefeGitleaks({ code: 126, stdout: '', stderr: ok, art: 'verlauf' }).fehler.length);
});

test('NFR-012: Geheimnis-Fund wird ohne den Wert gemeldet', () => {
  const stdout = JSON.stringify([{ RuleID: 'private-key', File: 'a.txt', StartLine: 1, Secret: 'GEHEIM', Match: 'GEHEIM' }]);
  const { fehler } = pruefeGitleaks({ code: 1, stdout, stderr: 'INF scanned ~5 bytes', art: 'baum' });
  assert.match(fehler.join(), /private-key.*a\.txt:1/);
  assert.doesNotMatch(fehler.join(), /GEHEIM/);
});
