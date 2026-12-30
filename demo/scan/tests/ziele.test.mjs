// Offline-Tests: was der Scan prüft (SBOMs, Lockfiles, Images).
import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, rmSync, utimesSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { ermittleImages, ermittleQuellen } from '../ziele.mjs';

const D = `sha256:${'a'.repeat(64)}`;

function projekt(t, dateien) {
  const wurzel = mkdtempSync(join(tmpdir(), 'ziele-'));
  t.after(() => rmSync(wurzel, { recursive: true, force: true }));
  for (const [pfad, inhalt] of Object.entries(dateien)) {
    mkdirSync(dirname(join(wurzel, pfad)), { recursive: true });
    writeFileSync(join(wurzel, pfad), inhalt);
  }
  return wurzel;
}

test('NFR-017: Image ohne Digest ist ein Fehler', (t) => {
  for (const [datei, inhalt] of [
    ['demo/a/Dockerfile', 'FROM nginx:1.30\n'],
    ['demo/a/Dockerfile', `FROM a@${D}\nCOPY --from=busybox /a /b\n`],
    ['demo/a/Dockerfile', `# syntax=docker/dockerfile:1\nFROM a@${D}\n`],
    ['demo/a/Dockerfile', `FROM a@${D}\nRUN --mount=type=bind,from=busybox,target=/x true\n`],
    ['demo/a/Dockerfile', 'ARG BASIS\nFROM ${BASIS}\n'],
    ['demo/compose.yaml', 'services:\n  x:\n    image: redis:7\n'],
    ['demo/compose.yaml', 'services:\n  x: { image: "redis:7" }\n'],
    ['demo/compose.yaml', `services:\n  x:\n    image: \${IMG:-a@${D}}\n`],
    ['demo/a/Dockerfile', 'FROM nginx@sha256:abc\n'],
  ]) {
    assert.ok(ermittleImages(projekt(t, { [datei]: inhalt })).fehler.length > 0, inhalt);
  }
});

test('NFR-017: fertige Images, Basis-Images und selbst zu bauende Dockerfiles werden unterschieden', (t) => {
  const wurzel = projekt(t, {
    'demo/a/Dockerfile': `ARG V=nginx@${D}\nFROM --platform=linux/amd64 \${V} AS bau\nFROM scratch\nCOPY --from=bau /a /b\nCOPY --from=0 /a /b\nFROM bau\n`,
    'demo/images/kc.Dockerfile': `FROM jdk@${D} AS bau\nFROM \\\n  quay.io/keycloak/keycloak:26@${D}\nCOPY --from=bau /a /b\n`,
    'demo/compose.yaml': `services:\n  eingang:\n    image: nginx@${D} # Kommentar\n  kc:\n    build:\n      context: ./images\n      dockerfile: kc.Dockerfile\n    image: devcafe/kc:lokal\n  kc2:\n    image: devcafe/kc:lokal\n`,
    'demo/scan/testdaten/Dockerfile': 'FROM ohne:digest\n',
    'demo/e2e/node_modules/x/Dockerfile': 'FROM ohne:digest\n',
  });
  const { final, basis, bauen, fehler } = ermittleImages(wurzel);
  assert.deepEqual(fehler, []);
  assert.deepEqual(final.map((i) => [i.ref, i.gebaut]).sort(), [['devcafe/kc:lokal', true], [`nginx@${D}`, false]]);
  // nginx wird direkt benutzt und zählt deshalb als fertiges Image, nicht doppelt als Basis.
  assert.deepEqual(basis.map((i) => i.ref).sort(), [`jdk@${D}`, `quay.io/keycloak/keycloak:26@${D}`]);
  assert.deepEqual(bauen, [{ datei: 'demo/a/Dockerfile', kontext: 'demo/a', benoetigt: [`nginx@${D}`] }]);
});

test('NFR-017: nicht auflösbares „build:“ ist ein Fehler', (t) => {
  for (const block of [
    'build: ./a', 'build: ./fehlt\n    image: x:lokal', 'build:\n      dockerfile_inline: FROM x\n    image: x:lokal',
    'build: ${ORT}\n    image: x:lokal', 'build: { context: ./a }\n    image: x:lokal',
  ]) {
    const wurzel = projekt(t, { 'demo/a/Dockerfile': `FROM a@${D}\n`, 'demo/compose.yaml': `services:\n  x:\n    ${block}\n` });
    assert.ok(ermittleImages(wurzel).fehler.length > 0, block);
  }
});

test('NFR-017: kein einziges Image ist ein Fehler', (t) => {
  assert.ok(ermittleImages(projekt(t, { 'demo/x.txt': '' })).fehler.length);
});

const basis = {
  'pom.xml': '<project><modules><module>bff</module><module>api</module></modules></project>',
  'bff/pom.xml': '<p/>',
  'api/pom.xml': '<p/>',
  'bff/target/bom.json': '{}',
  'api/target/bom.json': '{}',
  'tools/praesentation/pnpm-lock.yaml': '',
};
const ohne = (...pfade) => Object.fromEntries(Object.entries(basis).filter(([p]) => !pfade.includes(p)));

test('NFR-017: SBOMs je Modul und Lockfiles werden gefunden', (t) => {
  const { quellen, fehler } = ermittleQuellen(projekt(t, basis));
  assert.deepEqual(fehler, []);
  assert.deepEqual(quellen, ['bff/target/bom.json', 'api/target/bom.json', 'tools/praesentation/pnpm-lock.yaml']);
});

test('NFR-017: fehlende SBOM ist ein Fehler mit Hinweis auf den Teil java', (t) => {
  assert.match(ermittleQuellen(projekt(t, ohne('api/target/bom.json'))).fehler.join(), /api\/target\/bom\.json.*gate\.sh java/);
});

test('NFR-017: veraltete SBOM ist ein Fehler', (t) => {
  const wurzel = projekt(t, basis);
  utimesSync(join(wurzel, 'api/target/bom.json'), new Date(0), new Date(0));
  assert.match(ermittleQuellen(wurzel).fehler.join(), /veraltet.*gate\.sh java/);
});

test('NFR-017: vorhandener Client oder e2e ohne Lockfile ist ein Fehler', (t) => {
  for (const teil of ['client', 'demo/e2e']) {
    assert.match(ermittleQuellen(projekt(t, { ...basis, [`${teil}/package.json`]: '{}' })).fehler.join(), /pnpm-lock/);
    const mit = ermittleQuellen(projekt(t, { ...basis, [`${teil}/package.json`]: '{}', [`${teil}/pnpm-lock.yaml`]: '' }));
    assert.deepEqual(mit.fehler, []);
    assert.ok(mit.quellen.includes(`${teil}/pnpm-lock.yaml`));
  }
});
