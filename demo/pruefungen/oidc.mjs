// Kleine Helfer für betrieb.sh. Liest Antworten und Tokens von der Standardeingabe, damit nichts davon auf
// einer Befehlszeile steht. Schreibt Tokens nur in Dateien, nie in die Ausgabe.
import { readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const [befehl, ...argumente] = process.argv.slice(2);
const eingabe = readFileSync(0, 'utf8');
const inhalt = (jwt) => JSON.parse(Buffer.from(jwt.split('.')[1], 'base64url').toString('utf8'));
const feld = (objekt, pfad) => pfad.split('.').reduce((o, k) => o?.[k], objekt);
const zeige = (wert) => process.stdout.write(wert === undefined ? '' : typeof wert === 'object' ? JSON.stringify(wert) : String(wert));

if (befehl === 'json') {
  // Ein Feld einer JSON-Antwort.
  zeige(feld(JSON.parse(eingabe), argumente[0]));
} else if (befehl === 'ablegen') {
  // Jedes genannte Token in eine eigene Datei; gibt nur die Namen der fehlenden aus.
  const antwort = JSON.parse(eingabe);
  const [verzeichnis, ...namen] = argumente;
  for (const name of namen) {
    if (typeof antwort[name] === 'string') writeFileSync(join(verzeichnis, name), antwort[name], { mode: 0o600 });
    else process.stdout.write(`${name} `);
  }
} else if (befehl === 'anspruch') {
  // Ein Anspruch aus einem JWT (ohne Signaturprüfung, nur zum Nachsehen).
  zeige(feld(inhalt(eingabe), argumente[0]));
} else if (befehl === 'laufzeit') {
  const t = inhalt(eingabe);
  zeige(t.exp - t.iat);
} else if (befehl === 'formular') {
  // Zieladresse des Anmeldeformulars.
  const treffer = /<form[^>]*id="kc-form-login"[^>]*action="([^"]+)"/.exec(eingabe)
    ?? /<form[^>]*action="([^"]+)"[^>]*method="post"/i.exec(eingabe);
  zeige(treffer?.[1].replaceAll('&amp;', '&'));
} else {
  process.exit(2);
}
