// Prüft die gebaute Ausgabe gegen die Content Security Policy (NFR-015) und meldet die Größe des ersten Ladens.
import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { gzipSync } from 'node:zlib';

const ordner = process.argv[2];
const lese = (name) => readFileSync(join(ordner, name), 'utf8');
const html = lese('index.html').replace(/<!--[\s\S]*?-->/g, '');
const fehler = [];

for (const [muster, grund] of [
  [/<script(?![^>]*\ssrc=)[^>]*>/i, 'Skript in der Seite'],
  [/<style[\s>]/i, 'Stile in der Seite'],
  [/<[^>]*\s(on\w+|style)\s*=/i, 'Ereignis- oder Stil-Attribut'],
  [/<base[\s>]/i, '<base> widerspricht base-uri \'none\''],
  [/(src|href)\s*=\s*["']?\s*(https?:)?\/\//i, 'externe Ressource'],
]) {
  if (muster.test(html)) fehler.push(`index.html: ${grund}`);
}

const dateien = readdirSync(ordner);
for (const name of dateien.filter((d) => d.endsWith('.css'))) {
  if (/@import|url\(\s*["']?(https?:)?\/\//i.test(lese(name))) fehler.push(`${name}: externe Ressource`);
}
for (const name of dateien.filter((d) => d.endsWith('.js'))) {
  if (/\beval\(|new Function\(/.test(lese(name))) fehler.push(`${name}: eval oder new Function`);
}

const geladen = ['index.html', ...[...html.matchAll(/(?:src|href)="([^"]+\.(?:js|css))"/g)].map((m) => m[1])];
let roh = 0;
let komprimiert = 0;
for (const name of new Set(geladen)) {
  const inhalt = readFileSync(join(ordner, name));
  roh += inhalt.length;
  komprimiert += gzipSync(inhalt).length;
  console.log(`  ${name}: ${inhalt.length} B, gzip ${gzipSync(inhalt).length} B`);
}
console.log(`Erstes Laden: ${roh} B, gzip ${komprimiert} B`);

if (fehler.length > 0) {
  console.error(fehler.join('\n'));
  process.exit(1);
}
