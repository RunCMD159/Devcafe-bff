// Teil „scan“ des Gates: osv-scanner, Gitleaks und Selbsttests nebeneinander (NFR-012, NFR-017).
// Ergebnisse werden bewusst nicht zwischengespeichert: neue Schwachstellen sollen sofort auffallen.
import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { befunde, bewerte, deckt, nurImBasisImage, pruefeAusnahmen } from './auswertung.mjs';
import { pruefeArbeitsbaum, pruefeDockerfile, pruefeImage, pruefeQuellen, pruefeVerlauf, starte } from './laeufer.mjs';
import { ermittleImages, ermittleQuellen } from './ziele.mjs';

// Höchstens drei Container gleichzeitig (Rechner mit rund 8 GB). Die Selbsttests belegen einen Platz,
// weil sie ihre Container nacheinander starten.
const GLEICHZEITIG = 3;

const hier = fileURLToPath(new URL('.', import.meta.url));
const wurzel = join(hier, '..', '..');

async function selbsttests() {
  const tests = readdirSync(join(hier, 'tests')).filter((n) => n.endsWith('.test.mjs')).map((n) => join(hier, 'tests', n));
  if (tests.length === 0) return { fehler: ['Keine Selbsttests gefunden.'] };
  const umgebung = { ...process.env };
  delete umgebung.NODE_TEST_CONTEXT;
  const lauf = await starte(process.execPath, ['--test', '--test-concurrency=1', '--test-reporter=tap', ...tests], { env: umgebung });
  const zahl = (name) => Number(new RegExp(`^# ${name} (\\d+)`, 'm').exec(lauf.stdout)?.[1]);
  const gut = lauf.code === 0 && zahl('pass') > 0 && zahl('fail') === 0 && zahl('skipped') === 0;
  return {
    info: `${zahl('pass')} von ${zahl('tests')} Tests bestanden`,
    fehler: gut ? [] : ['Selbsttests fehlgeschlagen:', lauf.stdout, lauf.stderr],
  };
}

async function nebeneinander(auftraege) {
  const offen = [...auftraege];
  await Promise.all(Array.from({ length: GLEICHZEITIG }, async () => {
    for (let a = offen.shift(); a; a = offen.shift()) {
      const beginn = Date.now();
      try {
        a.ergebnis = await a.arbeit();
      } catch (e) {
        a.ergebnis = { fehler: [e.message] };
      }
      a.sekunden = (Date.now() - beginn) / 1000;
      console.log(`  ${a.ergebnis.fehler.length ? 'FEHLER' : 'fertig'}  ${a.name} (${a.sekunden.toFixed(1)} s)`);
    }
  }));
}

const kurz = (ref) => ref.replace(/@sha256:([0-9a-f]{12})[0-9a-f]+$/, '@sha256:$1…');

function zeile(b) {
  const wert = b.score === null ? 'ohne Bewertung' : `CVSS ${b.score.toFixed(1)}`;
  const kennungen = [...b.ids, ...b.auch.filter((a) => !b.ids.includes(a))].join(', ');
  return `  ${b.paket} ${b.version} | ${kennungen} | ${wert} | behoben in: ${b.behoben.join(', ') || 'unbekannt'} | ${b.quelle}`;
}

const fehler = [];
const ausnahmeDatei = pruefeAusnahmen(readFileSync(join(hier, 'ausnahmen.json'), 'utf8'), new Date().toISOString().slice(0, 10));
const quellen = ermittleQuellen(wurzel);
const images = ermittleImages(wurzel);
fehler.push(...ausnahmeDatei.fehler, ...quellen.fehler, ...images.fehler);

const image = (art, i) => ({ name: `${art} ${kurz(i.ref)}`, herkunft: `${kurz(i.ref)} (${i.dateien.join(', ')})`, arbeit: () => pruefeImage(i.ref) });
// Blockierend: was tatsächlich läuft, dazu SBOMs und Lockfiles.
const scans = [
  ...images.bauen.map((b) => ({ name: `Fertiges Image aus ${b.datei}`, herkunft: `fertiges Image aus ${b.datei}`, arbeit: () => pruefeDockerfile(wurzel, b) })),
  ...images.final.map((i) => image('Fertiges Image', i)),
  ...(quellen.quellen.length ? [{ name: `SBOMs und Lockfiles (${quellen.quellen.length})`, arbeit: () => pruefeQuellen(wurzel, quellen.quellen) }] : []),
];
// Nur zur Information. Fehlgeschlagene Läufe zählen trotzdem als Fehler.
const basisScans = images.basis.map((i) => image('Basis-/Build-Image (nur Information)', i));
const auftraege = [
  { name: 'Selbsttests', arbeit: selbsttests },
  ...scans,
  ...basisScans,
  { name: 'Gitleaks Git-Verlauf', arbeit: () => pruefeVerlauf(wurzel) },
  { name: 'Gitleaks Arbeitsverzeichnis', arbeit: () => pruefeArbeitsbaum(wurzel) },
];
await nebeneinander(auftraege);

for (const a of auftraege) {
  if (a.ergebnis.info) console.log(`${a.name}: ${a.ergebnis.info}`);
  if (a.ergebnis.fehler.length) fehler.push(`${a.name}: ${a.ergebnis.fehler.join('\n')}`);
}

// Auch Berichte fehlgeschlagener Läufe auswerten: ein Teilergebnis soll seine Funde zeigen.
const funde = (liste) => liste.flatMap((s) => (s.ergebnis.json
  ? befunde(s.ergebnis.json, s.herkunft).map((b) => ({ ...b, quelle: b.quelle.replace(/^\/eingang\//, '') }))
  : []));
const alle = funde(scans);
const { blockierend, ausgenommen, andereRedHat, niedrig } = bewerte(alle, ausnahmeDatei.ausnahmen);
const nurBasis = nurImBasisImage(funde(basisScans), alle);

const abschnitte = [
  ['Information: nur im Basis-/Build-Image, nicht im fertigen Image (blockiert nicht)', nurBasis],
  ['Information, unterhalb der Schwelle', niedrig],
  ['andere Red-Hat-Version, kein neuerer Fix für die installierte EL-Version (blockiert nicht)', andereRedHat],
  ['Durch eine Ausnahme abgedeckt', ausgenommen],
  ['BLOCKIEREND (hoch, kritisch oder ohne Bewertung)', blockierend],
];
for (const [titel, liste] of abschnitte) {
  if (liste.length) console.log(`\n${titel}: ${liste.length}\n${liste.map(zeile).join('\n')}`);
}
if (images.final.some((i) => i.gebaut)) {
  console.log('\nHinweis: Mit Compose gebaute Images werden geprüft, wie sie lokal liegen. Ob sie veraltet sind, erkennt der Scan nicht.');
}
for (const a of ausnahmeDatei.ausnahmen.filter((a) => !alle.some((b) => deckt(a, b)))) {
  console.log(`Hinweis: Ausnahme ${a.id} (${a.paket}) trifft auf keinen Fund zu und kann weg.`);
}
if (fehler.length) console.error(`\nFehler im Scan:\n${fehler.map((f) => `- ${f}`).join('\n')}`);
console.log(`\nScan: ${blockierend.length} blockierend, ${niedrig.length} niedriger, ${andereRedHat.length} andere Red-Hat-Version, ${nurBasis.length} nur im Basis-Image, ${ausgenommen.length} ausgenommen, ${fehler.length} Fehler.`);
process.exitCode = blockierend.length || fehler.length ? 1 : 0;
