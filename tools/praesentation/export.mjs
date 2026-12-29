// Erzeugt aus Markdown-Kapiteln HTML-Seiten ohne JavaScript und ein PDF.
// Aufruf: node export.mjs [quellordner] [zielordner]
import { createHash } from 'node:crypto';
import { createReadStream } from 'node:fs';
import { copyFile, mkdir, readdir, readFile, writeFile } from 'node:fs/promises';
import { createRequire } from 'node:module';
import path from 'node:path';
import { pipeline } from 'node:stream/promises';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { Marked } from 'marked';
import { chromium } from 'playwright-core';

const WURZEL = path.resolve(import.meta.dirname, '../..');
const STYLE = path.join(import.meta.dirname, 'style.css');
const MERMAID = path.join(path.dirname(createRequire(import.meta.url).resolve('mermaid')), 'mermaid.min.js');

// Schmale Spalten mit Umbruch und größerer Schrift, damit Abläufe auf A4 und am Beamer lesbar bleiben.
const MERMAID_EINSTELLUNGEN = {
  startOnLoad: false,
  securityLevel: 'strict',
  theme: 'neutral',
  fontFamily: 'sans-serif',
  sequence: {
    wrap: true, mirrorActors: false, width: 130, actorMargin: 30, messageMargin: 25, diagramMarginX: 10,
    actorFontSize: 16, messageFontSize: 16, noteFontSize: 16,
  },
};

// playwright-core prüft den Browser-Download nicht erkennbar auf Integrität, daher eigene Prüfsummen.
// Bei jedem Update von playwright-core neu ermitteln und mit dem Download von
// storage.googleapis.com/chrome-for-testing-public/<Version>/ abgleichen.
// Stand: Chrome Headless Shell 161.0.8219.4 (playwright-core 1.66.1)
const BROWSER_SHA256 = {
  'linux-x64': 'f97d08df3502f909fdcaec1d608ae12b3e0e9b461aa9414e6335a43aa1c764ad',
};

export async function pruefeBrowser(datei, plattform = `${process.platform}-${process.arch}`) {
  const erwartet = BROWSER_SHA256[plattform];
  if (!erwartet) throw new Error(`Für den Browser ist keine Prüfsumme hinterlegt: ${plattform}`);
  const hash = createHash('sha256');
  await pipeline(createReadStream(datei), hash);
  if (hash.digest('hex') !== erwartet) throw new Error(`Prüfsumme des Browsers stimmt nicht: ${datei}`);
}

export async function starteBrowser() {
  // Der Pfad des vollen Chromium steht fest; gestartet wird die kleinere Headless Shell derselben Revision.
  const datei = await findeHeadlessShell();
  await pruefeBrowser(datei);
  // Sandbox ausdrücklich an: Im Browser läuft fremder Code (mermaid).
  return chromium.launch({ executablePath: datei, chromiumSandbox: true });
}

async function findeHeadlessShell() {
  const voll = chromium.executablePath();
  const [, cache, revision] = voll.match(/^(.*)[\\/]chromium(?:_headless_shell)?-(\d+)[\\/]/) ?? [];
  if (!cache) throw new Error(`Unerwarteter Browser-Pfad: ${voll}`);
  const ordner = path.join(cache, `chromium_headless_shell-${revision}`);
  const dateien = await readdir(ordner, { recursive: true }).catch(() => []);
  const treffer = dateien.find((d) => /^chrome-headless-shell(\.exe)?$/.test(path.basename(d)) && path.dirname(d) !== '.');
  if (!treffer) throw new Error('Browser fehlt. Bitte zuerst „pnpm run install:browser“ ausführen.');
  return path.join(ordner, treffer);
}

export async function exportiere({ quelle, ziel, browser }) {
  const dateien = (await readdir(quelle)).filter((d) => d.endsWith('.md')).sort();
  const kapitel = await Promise.all(dateien.map(async (datei) => leseKapitel(quelle, datei)));
  await rendereDiagramme(browser, kapitel);

  await mkdir(ziel, { recursive: true });
  await copyFile(STYLE, path.join(ziel, 'style.css'));
  for (const k of kapitel) {
    await writeFile(path.join(ziel, `${k.name}.html`), seite(k.titel, k.html));
  }
  await schreibePdf(browser, kapitel, ziel);
}

async function leseKapitel(quelle, datei) {
  const markdown = await readFile(path.join(quelle, datei), 'utf8');
  const name = path.basename(datei, '.md');
  const diagramme = [];
  const marked = new Marked({
    renderer: {
      code({ text, lang }) {
        if (lang !== 'mermaid') return false;
        diagramme.push(text);
        return platzhalter(diagramme.length - 1);
      },
    },
  });
  const html = marked.parse(markdown);
  const titel = markdown.match(/^# (.+)$/m)?.[1] ?? name;
  return { name, titel, html, diagramme };
}

const platzhalter = (nummer) => `<!--diagramm-${nummer}-->`;

async function rendereDiagramme(browser, kapitel) {
  const seite = await browser.newPage();
  // mermaid ist fremder Code mit vielen Abhängigkeiten und bekommt deshalb kein Netzwerk.
  await seite.route('**/*', (route) => route.abort());
  await seite.addScriptTag({ path: MERMAID });
  await seite.evaluate((einstellungen) => {
    globalThis.mermaid.initialize(einstellungen);
  }, MERMAID_EINSTELLUNGEN);
  for (const k of kapitel) {
    for (const [nummer, quelltext] of k.diagramme.entries()) {
      const id = `${k.name}-diagramm-${nummer}`;
      const svg = await seite.evaluate(
        async ([i, q]) => (await globalThis.mermaid.render(i, q)).svg,
        [id, quelltext],
      );
      // Ersetzungsfunktion statt Text, damit „$“ im SVG nicht als Muster gilt.
      k.html = k.html.replace(platzhalter(nummer), () => `<figure class="diagramm">${svg}</figure>\n`);
    }
  }
  await seite.close();
}

async function schreibePdf(browser, kapitel, ziel) {
  const druck = path.join(ziel, 'druck.html');
  const inhalt = kapitel.map((k) => `<section class="kapitel">${k.html}</section>`).join('\n');
  await writeFile(druck, seite(kapitel[0]?.titel ?? 'Präsentation', inhalt));
  const s = await browser.newPage();
  await s.goto(pathToFileURL(druck).href);
  await s.pdf({ path: path.join(ziel, 'praesentation.pdf'), format: 'A4', preferCSSPageSize: true, printBackground: true, tagged: true, outline: true });
  await s.close();
}

const maskiere = (text) => text.replace(/[&<>"]/g, (z) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[z]);

function seite(titel, inhalt) {
  return `<!doctype html>
<html lang="de">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${maskiere(titel)}</title>
<link rel="stylesheet" href="style.css">
</head>
<body>
<main>
${inhalt}
</main>
</body>
</html>
`;
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const [quelle = path.join(WURZEL, 'docs/praesentation'), ziel = path.join(WURZEL, 'dist/praesentation')] = process.argv.slice(2);
  const browser = await starteBrowser();
  try {
    await exportiere({ quelle, ziel, browser });
    console.log(`Export fertig: ${ziel}`);
  } finally {
    await browser.close();
  }
}
