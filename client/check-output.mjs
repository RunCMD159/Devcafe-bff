// Checks the built output against the Content Security Policy (NFR-015) and reports the size of the initial load.
import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { gzipSync } from 'node:zlib';

const directory = process.argv[2];
const readFile = (name) => readFileSync(join(directory, name), 'utf8');
const html = readFile('index.html').replace(/<!--[\s\S]*?-->/g, '');
const errors = [];

for (const [pattern, reason] of [
  [/<script(?![^>]*\ssrc=)[^>]*>/i, 'script in the page'],
  [/<style[\s>]/i, 'styles in the page'],
  [/<[^>]*\s(on\w+|style)\s*=/i, 'event or style attribute'],
  [/<base[\s>]/i, '<base> contradicts base-uri \'none\''],
  [/(src|href)\s*=\s*["']?\s*(https?:)?\/\//i, 'external resource'],
]) {
  if (pattern.test(html)) errors.push(`index.html: ${reason}`);
}

const files = readdirSync(directory);
for (const name of files.filter((d) => d.endsWith('.css'))) {
  if (/@import|url\(\s*["']?(https?:)?\/\//i.test(readFile(name))) errors.push(`${name}: external resource`);
}
for (const name of files.filter((d) => d.endsWith('.js'))) {
  if (/\beval\(|new Function\(/.test(readFile(name))) errors.push(`${name}: eval or new Function`);
}

const loaded = ['index.html', ...[...html.matchAll(/(?:src|href)="([^"]+\.(?:js|css))"/g)].map((m) => m[1])];
let raw = 0;
let compressed = 0;
for (const name of new Set(loaded)) {
  const content = readFileSync(join(directory, name));
  raw += content.length;
  compressed += gzipSync(content).length;
  console.log(`  ${name}: ${content.length} B, gzip ${gzipSync(content).length} B`);
}
console.log(`Initial load: ${raw} B, gzip ${compressed} B`);

if (errors.length > 0) {
  console.error(errors.join('\n'));
  process.exit(1);
}
