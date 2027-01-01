// Startet die Scanner in Containern. Eingaben nur lesend, kein Docker-Socket, nie automatisches Laden.
import { execFile, execFileSync, spawn } from 'node:child_process';
import { copyFileSync, lstatSync, mkdirSync, mkdtempSync, readlinkSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { pruefeGitleaks, pruefeScannerLauf } from './auswertung.mjs';

export const OSV_IMAGE = 'ghcr.io/google/osv-scanner:v2.8.0@sha256:ac5adadd5ad1bedcb2b09b68f7955084237754dbcc2cb77220fdb05d3d71cb7e';
export const GITLEAKS_IMAGE = 'ghcr.io/gitleaks/gitleaks:v8.30.1@sha256:c00b6bd0aeb3071cbcb79009cb16a60dd9e0a7c60e2be9ab65d25e6bc8abbb7f';
const ZEITLIMIT_MS = 5 * 60 * 1000;

const container = new Set();
const ordner = new Set();
const marken = new Set();
let nummer = 0;

function raeumeAuf() {
  for (const name of container) {
    try {
      execFileSync('docker', ['kill', name], { stdio: 'ignore' });
    } catch { /* schon beendet */ }
  }
  for (const marke of marken) {
    try {
      execFileSync('docker', ['image', 'rm', marke], { stdio: 'ignore' });
    } catch { /* noch nicht gebaut */ }
  }
  for (const pfad of ordner) rmSync(pfad, { recursive: true, force: true });
}
for (const signal of ['SIGINT', 'SIGTERM']) {
  process.once(signal, () => {
    raeumeAuf();
    process.exit(130);
  });
}

async function mitOrdner(arbeit) {
  const pfad = mkdtempSync(join(tmpdir(), 'devcafe-scan-'));
  ordner.add(pfad);
  try {
    return await arbeit(pfad);
  } finally {
    rmSync(pfad, { recursive: true, force: true });
    ordner.delete(pfad);
  }
}

export function starte(befehl, argumente, optionen = {}) {
  return new Promise((fertig) => {
    const kind = spawn(befehl, argumente, { stdio: ['ignore', 'pipe', 'pipe'], ...optionen });
    const aus = [];
    const fehler = [];
    kind.stdout.on('data', (d) => aus.push(d));
    kind.stderr.on('data', (d) => fehler.push(d));
    const ende = (code) => fertig({ code, stdout: Buffer.concat(aus).toString(), stderr: Buffer.concat(fehler).toString() });
    kind.on('error', (e) => {
      fehler.push(Buffer.from(e.message));
      ende(null);
    });
    kind.on('close', ende);
  });
}

async function imContainer(dockerArgumente, image, argumente) {
  const name = `devcafe-scan-${process.pid}-${++nummer}`;
  container.add(name);
  const benutzer = process.getuid ? ['--user', `${process.getuid()}:${process.getgid()}`] : [];
  const uhr = setTimeout(() => execFile('docker', ['kill', name], () => {}), ZEITLIMIT_MS);
  try {
    return await starte('docker', ['run', '--rm', '--pull', 'never', '--name', name, ...benutzer, ...dockerArgumente, image, ...argumente]);
  } finally {
    clearTimeout(uhr);
    container.delete(name);
  }
}

const ende = (text, zeilen = 5) => text.trim().split('\n').slice(-zeilen).join('\n');

function mitAusgabe(ergebnis, stderr) {
  if (ergebnis.fehler.length) ergebnis.fehler.push(ende(stderr));
  return ergebnis;
}

// Leere Konfiguration: sonst könnte eine osv-scanner.toml neben einer Quelle Funde ausblenden.
// Ausnahmen gibt es nur in ausnahmen.json.
async function osv(mounts, argumente, erwartet) {
  return mitOrdner(async (tmp) => {
    const konfiguration = join(tmp, 'osv-scanner.toml');
    writeFileSync(konfiguration, '');
    const lauf = await imContainer(
      ['-v', `${konfiguration}:/konfig/osv-scanner.toml:ro`, ...mounts],
      OSV_IMAGE,
      ['scan', ...argumente, '--config', '/konfig/osv-scanner.toml', '--no-resolve', '--all-packages', '--all-vulns', '--format', 'json'],
    );
    return mitAusgabe(pruefeScannerLauf({ ...lauf, erwartet }), lauf.stderr);
  });
}

export function pruefeQuellen(wurzel, quellen) {
  return osv(
    quellen.flatMap((q) => ['-v', `${join(wurzel, q)}:/eingang/${q}:ro`]),
    ['source', ...quellen.flatMap((q) => ['-L', `/eingang/${q}`])],
    quellen.map((q) => `/eingang/${q}`),
  );
}

// Liefert eine Fehlermeldung, wenn das Image fehlt, sonst null.
async function fehltLokal(ref) {
  const lokal = await starte('docker', ['image', 'inspect', '--format', '{{.Id}}', ref]);
  if (lokal.code === 0) return null;
  return { fehler: [`Image nicht lokal vorhanden: ${ref}\nBitte selbst laden (docker pull) oder bauen; der Scan lädt nichts nach.`, ende(lokal.stderr)] };
}

// Baut ein Dockerfile, das kein Compose-Dienst baut, und prüft das Ergebnis. --pull=false allein würde
// fehlende Images trotzdem laden, deshalb vorher die lokale Prüfung.
export async function pruefeDockerfile(wurzel, { datei, kontext, benoetigt }) {
  for (const ref of benoetigt) {
    const fehlt = await fehltLokal(ref);
    if (fehlt) return fehlt;
  }
  const name = datei.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');
  const marke = `devcafe-scan/${name}:lauf-${process.pid}`;
  marken.add(marke);
  try {
    const bau = await starte(
      'docker',
      ['build', '--pull=false', '--load', '--progress=plain', '-f', join(wurzel, datei), '-t', marke, join(wurzel, kontext)],
      { timeout: ZEITLIMIT_MS },
    );
    if (bau.code !== 0) return { fehler: [`Bauen von ${datei} ist fehlgeschlagen:`, ende(bau.stdout + bau.stderr, 40)] };
    return await pruefeImage(marke);
  } finally {
    await starte('docker', ['image', 'rm', marke]);
    marken.delete(marke);
  }
}

export async function pruefeImage(ref) {
  const fehlt = await fehltLokal(ref);
  if (fehlt) return fehlt;
  return mitOrdner(async (tmp) => {
    const archiv = join(tmp, 'image.tar');
    const gespeichert = await starte('docker', ['save', '-o', archiv, ref]);
    if (gespeichert.code !== 0) return { fehler: [`docker save ist fehlgeschlagen: ${ref}`, ende(gespeichert.stderr)] };
    // baseimage würde Schicht-Prüfsummen an deps.dev senden; erlaubt sind nur Paketnamen und Versionen an osv.dev.
    // Das --archive-Argument steht zuletzt.
    return osv(['-v', `${archiv}:/eingang/image.tar:ro`], ['image', '--x-disable-plugins', 'baseimage', '--archive', '/eingang/image.tar'], null);
  });
}

const git = (wurzel, ...argumente) => execFileSync('git', ['-C', wurzel, ...argumente], { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 });

async function gitleaks(mounts, befehl, art) {
  const lauf = await imContainer(
    ['--network', 'none', ...mounts],
    GITLEAKS_IMAGE,
    [...befehl, '--redact', '--no-banner', '--no-color', '--report-format', 'json', '--report-path', '/dev/stdout'],
  );
  return mitAusgabe(pruefeGitleaks({ ...lauf, art }), lauf.stderr);
}

// In einem Worktree ist .git eine Datei, die aus dem Verzeichnis hinaus zeigt. Deshalb beide Orte
// lesend unter ihrem echten Pfad einbinden, damit der Verweis im Container aufgeht.
export function pruefeVerlauf(wurzel) {
  const [oben, gemeinsam] = git(wurzel, 'rev-parse', '--path-format=absolute', '--show-toplevel', '--git-common-dir').trim().split('\n');
  return gitleaks(
    ['-v', `${oben}:${oben}:ro`, '-v', `${gemeinsam}:${gemeinsam}:ro`,
      '-e', 'GIT_CONFIG_COUNT=1', '-e', 'GIT_CONFIG_KEY_0=safe.directory', '-e', `GIT_CONFIG_VALUE_0=${oben}`],
    ['git', oben],
    'verlauf',
  );
}

// Aktueller Stand aller versionierten und noch nicht ignorierten Dateien; Ignoriertes (demo/.lokal/) bleibt außen vor.
export function pruefeArbeitsbaum(wurzel) {
  return mitOrdner(async (tmp) => {
    for (const datei of git(wurzel, 'ls-files', '-z', '--cached', '--others', '--exclude-standard').split('\0').filter(Boolean)) {
      const quelle = join(wurzel, datei);
      const art = lstatSync(quelle, { throwIfNoEntry: false });
      // Gelöschte Dateien und fremde Repositories (Verzeichniseinträge) überspringen.
      if (!art || art.isDirectory()) continue;
      mkdirSync(dirname(join(tmp, datei)), { recursive: true });
      if (art.isSymbolicLink()) writeFileSync(join(tmp, datei), readlinkSync(quelle));
      else copyFileSync(quelle, join(tmp, datei));
    }
    return gitleaks(['-v', `${tmp}:/scan:ro`], ['dir', '/scan'], 'baum');
  });
}
