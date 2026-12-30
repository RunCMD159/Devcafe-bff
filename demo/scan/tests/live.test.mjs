// Tests gegen die echten Scanner-Images. Brauchen Docker, der erste zusätzlich Zugriff auf api.osv.dev.
import test from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { generateKeyPairSync } from 'node:crypto';
import { copyFileSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { befunde, bewerte } from '../auswertung.mjs';
import { GITLEAKS_IMAGE, pruefeArbeitsbaum, pruefeDockerfile, pruefeQuellen, pruefeVerlauf } from '../laeufer.mjs';

function ordner(t) {
  const pfad = mkdtempSync(join(tmpdir(), 'live-'));
  t.after(() => rmSync(pfad, { recursive: true, force: true }));
  return pfad;
}

test('NFR-017: echter Scanner findet Log4Shell und der Scan scheitert', async (t) => {
  const wurzel = ordner(t);
  copyFileSync(fileURLToPath(new URL('../testdaten/log4j-verwundbar.sbom.testfixture', import.meta.url)), join(wurzel, 'bom.json'));
  const lauf = await pruefeQuellen(wurzel, ['bom.json']);
  assert.deepEqual(lauf.fehler, []);
  const { blockierend } = bewerte(befunde(lauf.json, 'sbom'), []);
  assert.ok(blockierend.some((b) => b.ids.includes('CVE-2021-44228')));
});

test('NFR-012: Gitleaks findet Schlüssel im Verlauf und in noch nicht eingecheckten Dateien, auch im Worktree', async (t) => {
  const basis = ordner(t);
  const haupt = join(basis, 'haupt');
  const zweig = join(basis, 'zweig');
  const git = (...args) => execFileSync('git', ['-c', 'user.name=t', '-c', 'user.email=t@example.com', '-c', 'commit.gpgsign=false',
    '-c', 'core.hooksPath=/dev/null', ...args], { stdio: 'pipe' });
  // Wird zur Laufzeit erzeugt, damit im Repository nie ein Schlüssel steht.
  const schluessel = () => generateKeyPairSync('rsa', { modulusLength: 2048 }).privateKey.export({ type: 'pkcs8', format: 'pem' });
  git('init', '-q', haupt);
  writeFileSync(join(haupt, 'eingecheckt.txt'), schluessel());
  git('-C', haupt, 'add', '.');
  git('-C', haupt, 'commit', '-qm', 'x');
  git('-C', haupt, 'worktree', 'add', '-q', zweig);
  writeFileSync(join(zweig, 'neu.txt'), schluessel());

  const verlauf = await pruefeVerlauf(zweig);
  assert.match(verlauf.fehler.join(), /private-key.*eingecheckt\.txt/);
  const baum = await pruefeArbeitsbaum(zweig);
  assert.match(baum.fehler.join(), /private-key.*neu\.txt/);
  assert.doesNotMatch(verlauf.fehler.join() + baum.fehler.join(), /BEGIN/);
});

test('NFR-017: Fehler beim Bauen lässt den Scan scheitern und zeigt die Ausgabe', async (t) => {
  const wurzel = ordner(t);
  // Das Gitleaks-Image braucht das Gate ohnehin, es hat eine Shell und ist lokal vorhanden.
  const basis = GITLEAKS_IMAGE;
  writeFileSync(join(wurzel, 'Dockerfile'), `FROM ${basis}\nRUN echo absichtlich-kaputt && false\n`);
  const lauf = await pruefeDockerfile(wurzel, { datei: 'Dockerfile', kontext: '.', benoetigt: [basis] });
  assert.match(lauf.fehler.join(), /Bauen/);
  assert.match(lauf.fehler.join(), /absichtlich-kaputt/);
});

test('NFR-017: fehlendes Basis-Image wird gemeldet, nicht geladen', async (t) => {
  const fehlt = `nginx@sha256:${'0'.repeat(64)}`;
  const lauf = await pruefeDockerfile(ordner(t), { datei: 'Dockerfile', kontext: '.', benoetigt: [fehlt] });
  assert.match(lauf.fehler.join(), /nicht lokal vorhanden/);
});
