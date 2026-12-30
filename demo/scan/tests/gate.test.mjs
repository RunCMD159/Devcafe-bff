// Verhalten von demo/gate.sh in einem nachgebauten Projekt, ohne Maven, pnpm und Docker.
import test from 'node:test';
import assert from 'node:assert/strict';
import { chmodSync, copyFileSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { tmpdir } from 'node:os';
import { delimiter, join } from 'node:path';

function gate(t, args, { client = false, e2e = false, mvn = 0 } = {}) {
  const wurzel = mkdtempSync(join(tmpdir(), 'gate-'));
  t.after(() => rmSync(wurzel, { recursive: true, force: true }));
  for (const ordner of ['demo/scan', 'bin']) mkdirSync(join(wurzel, ordner), { recursive: true });
  copyFileSync(new URL('../../gate.sh', import.meta.url), join(wurzel, 'demo/gate.sh'));
  const protokoll = join(wurzel, 'aufrufe');
  writeFileSync(protokoll, '');
  const skript = (pfad, text) => { writeFileSync(join(wurzel, pfad), text); chmodSync(join(wurzel, pfad), 0o755); };
  skript('mvnw', `#!/bin/sh\necho "mvnw $*" >> "${protokoll}"\nexit ${mvn}\n`);
  skript('bin/pnpm', `#!/bin/sh\necho "pnpm $*" >> "${protokoll}"\n`);
  writeFileSync(join(wurzel, 'demo/scan/scan.mjs'),
    `import { appendFileSync } from 'node:fs'; appendFileSync(${JSON.stringify(protokoll)}, 'scan\\n');`);
  for (const [vorhanden, ordner] of [[client, 'client'], [e2e, 'demo/e2e']]) {
    if (!vorhanden) continue;
    mkdirSync(join(wurzel, ordner), { recursive: true });
    writeFileSync(join(wurzel, ordner, 'package.json'), '{}');
  }
  const lauf = spawnSync('bash', [join(wurzel, 'demo/gate.sh'), ...args], {
    encoding: 'utf8', env: { ...process.env, PATH: `${join(wurzel, 'bin')}${delimiter}${process.env.PATH}` },
  });
  return { code: lauf.status, text: lauf.stdout + lauf.stderr, aufrufe: readFileSync(protokoll, 'utf8').trim().split('\n').filter(Boolean) };
}

test('NFR-017: unbekannter Teil zeigt den Aufruf und startet nichts', (t) => {
  const r = gate(t, ['java', 'quatsch']);
  assert.equal(r.code, 2);
  assert.match(r.text, /Aufruf:/);
  assert.deepEqual(r.aufrufe, []);
});

test('NFR-017: ohne Angabe java, client, scan; Fehlendes ist sichtbar und nie bestanden', (t) => {
  const r = gate(t, []);
  assert.equal(r.code, 0, r.text);
  assert.match(r.text, /client\s+nicht vorhanden/);
  assert.doesNotMatch(r.text, /client\s+bestanden/);
  assert.match(r.text, /NICHT alles geprüft/);
  assert.doesNotMatch(r.text, /Alle Teile bestanden/);
  assert.deepEqual(r.aufrufe, ['mvnw -B verify', 'scan']);
});

test('NFR-017: ausdrücklich verlangter fehlender Teil schlägt fehl', (t) => {
  for (const teil of ['client', 'e2e']) {
    const r = gate(t, [teil]);
    assert.equal(r.code, 1, r.text);
    assert.match(r.text, new RegExp(`${teil}\\s+nicht vorhanden`));
  }
});

test('NFR-017: nach einem Fehler laufen die übrigen Teile weiter', (t) => {
  const r = gate(t, [], { client: true, mvn: 1 });
  assert.equal(r.code, 1);
  assert.match(r.text, /java\s+FEHLGESCHLAGEN/);
  assert.match(r.text, /client\s+bestanden/);
  assert.deepEqual(r.aufrufe, ['mvnw -B verify', 'pnpm -C client gate', 'scan']);
});

test('NFR-017: scan läuft nach java und client, jeder Teil nur einmal', (t) => {
  const r = gate(t, ['scan', 'e2e', 'java', 'java'], { e2e: true });
  assert.equal(r.code, 0, r.text);
  assert.deepEqual(r.aufrufe, ['mvnw -B verify', 'scan', 'pnpm -C demo/e2e gate']);
});
