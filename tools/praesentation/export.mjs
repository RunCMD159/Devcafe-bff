// Erzeugt aus Markdown-Kapiteln HTML-Seiten ohne JavaScript und ein PDF.
// Reihenfolge und Umfang bestimmt die Liste unter „## Kapitel“ in der README.md des Quellordners.
// Aufruf: node export.mjs [quellordner] [zielordner]
import { createHash } from 'node:crypto';
import { createReadStream } from 'node:fs';
import { chmod, copyFile, lstat, mkdir, mkdtemp, readdir, readFile, realpath, rename, rm, stat, writeFile } from 'node:fs/promises';
import { createRequire } from 'node:module';
import path from 'node:path';
import { pipeline } from 'node:stream/promises';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { Marked, Parser } from 'marked';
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

// Inhaltsbreite von A4 bei 15 mm Rand in CSS-Pixeln (96 dpi); muss zu @page in style.css passen.
const A4_INHALT_PX = Math.round(((210 - 2 * 15) / 25.4) * 96);
// Darunter ist ein Diagramm auf Papier nicht mehr lesbar. Niemand merkt das beim Export, daher bricht er ab.
const MIN_SCHRIFT_PT = 8;
// Mermaid schreibt Texte mit etwa 16 px. So weit darf ein Diagramm am Bildschirm schrumpfen (ergibt 12 px),
// darunter rollt stattdessen seine Figur quer.
const MIN_MASSSTAB_BILDSCHIRM = 0.75;
// Der Punkt kommt in keinem Überschriften-Anker vor, daher ist die ID nie doppelt.
const INHALT_ID = 'haupt.inhalt';

// Kennzeichnet einen Ordner als eigene Ausgabe; nur solche werden ersetzt.
const MARKE = '.praesentation-export';
const UEBERSICHT = 'README.md';
const BILDENDUNG = /\.(png|jpe?g|gif|svg|webp|avif)$/i;
// Seiten werden als Dateien geöffnet. Chromium ordnet dabei auch Dateien neben der Seite 'self' zu;
// 'unsafe-inline' ist nur für die Stile nötig, die mermaid in seine SVGs schreibt.
const CSP = "default-src 'none'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; base-uri 'none'; form-action 'none'";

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

export async function exportiere({ quelle, ziel, browser, druckBehalten = false }) {
  ziel = path.resolve(ziel);
  await pruefeZiel(ziel);
  const { kapitel, bilder } = await leseQuelle(quelle);
  await rendereDiagramme(browser, kapitel);

  await mkdir(path.dirname(ziel), { recursive: true });
  // Nachbarordner, damit das Umbenennen am Ende auf demselben Dateisystem bleibt.
  const neu = await mkdtemp(`${ziel}.neu-`);
  try {
    await chmod(neu, 0o755);
    await schreibeSeiten(kapitel, neu);
    for (const [relativ, datei] of bilder) {
      await mkdir(path.dirname(path.join(neu, relativ)), { recursive: true });
      await copyFile(datei, path.join(neu, relativ));
    }
    await schreibePdf(browser, kapitel, neu);
    if (!druckBehalten) await rm(path.join(neu, 'druck.html'));
    await writeFile(path.join(neu, MARKE), 'Von export.mjs erzeugt. Der Ordner wird beim nächsten Export ersetzt.\n');
    await ersetze(ziel, neu);
  } finally {
    await rm(neu, { recursive: true, force: true });
  }
}

// Schützt davor, mit einem falsch angegebenen Zielordner fremde Dateien zu löschen.
async function pruefeZiel(ziel) {
  const info = await lstat(ziel).catch((fehler) => {
    if (fehler.code === 'ENOENT') return null;
    throw fehler;
  });
  if (!info) return;
  if (info.isDirectory()) {
    const inhalt = await readdir(ziel);
    if (inhalt.length === 0 || inhalt.includes(MARKE)) return;
  }
  throw new Error(`Zielordner enthält fremden Inhalt und wird nicht ersetzt: ${ziel}`);
}

async function ersetze(ziel, neu) {
  // Erneut prüfen: Während des Exports kann sich der Ordner geändert haben.
  await pruefeZiel(ziel);
  const alt = `${neu}.alt`;
  const vorhanden = await rename(ziel, alt).then(() => true, (fehler) => {
    if (fehler.code === 'ENOENT') return false;
    throw fehler;
  });
  try {
    await rename(neu, ziel);
  } catch (fehler) {
    if (vorhanden) await rename(alt, ziel);
    throw fehler;
  }
  await rm(alt, { recursive: true, force: true });
}

// Liest alle Kapitel und sammelt sämtliche Fehler, damit ein Lauf alle Stellen nennt.
async function leseQuelle(quelle) {
  const fehler = [];
  const vorhanden = (await readdir(quelle, { withFileTypes: true }))
    .filter((e) => !e.isDirectory() && e.name.endsWith('.md'))
    .map((e) => e.name)
    .sort();
  if (!vorhanden.includes(UEBERSICHT)) abbrechen([`${UEBERSICHT}: fehlt im Quellordner ${quelle}`]);

  const uebersicht = await leseKapitel(quelle, UEBERSICHT);
  const liste = leseKapitelliste(uebersicht.tokens, fehler);
  const kapitel = [uebersicht];
  for (const datei of liste) {
    if (!vorhanden.includes(datei)) fehler.push(`${datei}: steht in der Kapitelliste, fehlt aber im Quellordner`);
    else kapitel.push(await leseKapitel(quelle, datei));
  }
  for (const datei of vorhanden) {
    if (datei !== UEBERSICHT && !liste.includes(datei)) fehler.push(`${datei}: steht nicht in der Kapitelliste der ${UEBERSICHT}`);
  }

  kapitel.forEach((k, i) => {
    k.praefix = `k${i}`;
    pruefeHtml(k, fehler);
    vergibAnker(k, fehler);
  });
  const bilder = new Map();
  for (const k of kapitel) {
    pruefeLinks(k, kapitel, liste, fehler);
    await pruefeBilder(k, quelle, bilder, fehler);
  }
  if (fehler.length) abbrechen(fehler);
  return { kapitel, bilder };
}

function abbrechen(fehler) {
  // Jede Meldung bleibt in einer Zeile, die mit dem Dateinamen beginnt.
  throw new Error(fehler.map((f) => f.replace(/\s*\n\s*/g, ' ')).join('\n'));
}

const istDiagramm = (token) => token.lang?.split(/\s/)[0] === 'mermaid';

async function leseKapitel(quelle, datei) {
  const markdown = await readFile(path.join(quelle, datei), 'utf8');
  const diagramme = [];
  const marked = new Marked({
    renderer: {
      code(token) {
        if (!istDiagramm(token)) return false;
        diagramme.push(token.text);
        return platzhalter(diagramme.length - 1);
      },
      heading({ tokens, depth, id }) {
        return `<h${depth} id="${maskiere(id)}">${this.parser.parseInline(tokens)}</h${depth}>\n`;
      },
    },
  });
  const name = datei === UEBERSICHT ? 'index' : path.basename(datei, '.md');
  return { datei, name, marked, tokens: marked.lexer(markdown), diagramme };
}

// Alle Tokens eines Typs in Dokumentreihenfolge, auch aus Listen und Tabellen.
function sammle(tokens, typ) {
  const treffer = [];
  new Marked().walkTokens(tokens, (t) => {
    if (t.type === typ) treffer.push(t);
  });
  return treffer;
}

const kapitelUeberschrift = (tokens) => tokens.findIndex((t) => t.type === 'heading' && t.depth === 2 && t.text.trim() === 'Kapitel');

function leseKapitelliste(tokens, fehler) {
  const start = kapitelUeberschrift(tokens);
  const danach = start < 0 ? [] : tokens.slice(start + 1);
  const ende = danach.findIndex((t) => t.type === 'heading');
  const liste = danach.slice(0, ende < 0 ? danach.length : ende).find((t) => t.type === 'list');
  if (!liste) {
    fehler.push(`${UEBERSICHT}: unter „## Kapitel“ fehlt die Liste der Kapitel`);
    return [];
  }
  // Der Druck lässt die Liste aus; ein Diagramm darin ginge verloren und verschöbe die Nummern der übrigen.
  if (sammle([liste], 'code').some(istDiagramm)) fehler.push(`${UEBERSICHT}: Diagramm innerhalb der Kapitelliste ist nicht erlaubt`);
  const dateien = [];
  for (const eintrag of liste.items) {
    const link = sammle([eintrag], 'link')[0];
    const datei = link ? dekodiere(link.href).replace(/^\.\//, '') : '';
    // „index“ und „druck“ sind für erzeugte Seiten reserviert.
    if (!/^[^/\\#?:]+\.md$/.test(datei) || /^(README|index|druck)\.md$/i.test(datei)) {
      fehler.push(`${UEBERSICHT}: Eintrag der Kapitelliste ist kein Link auf ein Kapitel: ${eintrag.text.trim()}`);
    } else if (dateien.includes(datei)) {
      fehler.push(`${UEBERSICHT}: Kapitel doppelt in der Liste: ${datei}`);
    } else {
      dateien.push(datei);
    }
  }
  return dateien;
}

// Rohes HTML könnte Skripte oder fremde Quellen einschleusen; nur Kommentare werden still entfernt.
function pruefeHtml(k, fehler) {
  for (const t of sammle(k.tokens, 'html')) {
    if (!/^(\s*<!--(?:(?!-->)[\s\S])*-->)+\s*$/.test(t.raw)) fehler.push(`${k.datei}: rohes HTML ist nicht erlaubt: ${t.raw.trim()}`);
    t.text = '';
  }
}

// IDs wie auf Git-Plattformen, damit dieselben Sprungmarken auch dort funktionieren.
function vergibAnker(k, fehler) {
  const vergeben = new Set();
  k.anker = [];
  for (const t of sammle(k.tokens, 'heading')) {
    const text = klartext(t.tokens, (code) => fehler.push(`${k.datei}: unbekannter Zeichencode in Überschrift: ${code}`));
    const basis = text.toLowerCase().replace(/[^\p{L}\p{M}\p{N}\p{Pc} -]/gu, '').replace(/ /g, '-');
    let anker = basis;
    for (let n = 1; vergeben.has(anker); n++) anker = `${basis}-${n}`;
    vergeben.add(anker);
    k.anker.push({ token: t, anker });
    if (t.depth === 1) k.titel ??= text;
  }
  k.titel ??= k.name;
}

// Nur gebräuchliche Namen; andere werden gemeldet, statt als Rohtext in Titel und Anker zu geraten.
const ZEICHEN = {
  amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: '\u00a0', shy: '\u00ad', ndash: '–', mdash: '—', hellip: '…',
  bdquo: '„', ldquo: '“', rdquo: '”', rarr: '→', auml: 'ä', ouml: 'ö', uuml: 'ü', Auml: 'Ä', Ouml: 'Ö', Uuml: 'Ü', szlig: 'ß',
};
const klartext = (tokens, meldeUnbekannt) => Parser.parseInline(tokens)
  .replace(/<[^>]*>/g, '')
  .replace(/&(?:#(\d+)|#x([\da-f]+)|([a-z][a-z\d]*));/gi, (code, dezimal, hex, name) => {
    const nummer = dezimal ? Number(dezimal) : parseInt(hex, 16);
    const zeichen = name ? ZEICHEN[name] : nummer <= 0x10ffff && String.fromCodePoint(nummer);
    if (!zeichen) meldeUnbekannt(code);
    return zeichen || code;
  })
  .trim();

function dekodiere(text) {
  try {
    return decodeURIComponent(text);
  } catch {
    return text;
  }
}

const adresse = (relativ) => relativ.split('/').map(encodeURIComponent).join('/');
const hatSchema = (href) => /^([a-z][a-z0-9+.-]*:|\/\/)/i.test(href);

// Merkt je Link das Ziel für die Einzelseiten und für das gemeinsame Druckdokument.
function pruefeLinks(k, kapitel, liste, fehler) {
  k.links = [];
  for (const t of sammle(k.tokens, 'link')) {
    if (/^(https?|mailto):/i.test(t.href)) continue;
    const meldung = () => fehler.push(`${k.datei}: Link ohne gültiges Ziel: ${t.href}`);
    if (!t.href) {
      meldung();
      continue;
    }
    const [, pfad, anker] = t.href.match(/^([^#]*)(?:#(.*))?$/s);
    const datei = pfad ? path.posix.normalize(dekodiere(pfad)) : k.datei;
    const zielKapitel = hatSchema(t.href) ? undefined : kapitel.find((z) => z.datei === datei);
    if (!zielKapitel) {
      // Ein gelistetes, aber fehlendes Kapitel ist schon gemeldet.
      if (hatSchema(t.href) || !liste.includes(datei)) meldung();
      continue;
    }
    const sprung = anker ? dekodiere(anker) : '';
    if (sprung && !zielKapitel.anker.some((a) => a.anker === sprung)) {
      meldung();
      continue;
    }
    const seitenAnker = sprung ? `#${sprung}` : '';
    k.links.push({
      token: t,
      seite: pfad ? `${adresse(`${zielKapitel.name}.html`)}${seitenAnker}` : seitenAnker || '#',
      druck: `#${zielKapitel.praefix}${sprung ? `-${sprung}` : ''}`,
    });
  }
}

async function pruefeBilder(k, quelle, bilder, fehler) {
  const wurzel = await realpath(quelle);
  for (const t of sammle(k.tokens, 'image')) {
    const melde = (grund) => fehler.push(`${k.datei}: ${grund}: ${t.href}`);
    if (hatSchema(t.href)) {
      melde('Bild von außerhalb ist nicht erlaubt');
      continue;
    }
    const relativ = path.posix.normalize(dekodiere(t.href));
    const datei = await realpath(path.join(wurzel, relativ)).catch(() => null);
    if (path.posix.isAbsolute(relativ) || relativ.startsWith('../') || (datei && !datei.startsWith(wurzel + path.sep))) {
      melde('Bild liegt außerhalb des Quellordners');
    } else if (!datei || !(await stat(datei)).isFile()) {
      melde('Bild fehlt');
    } else if (!BILDENDUNG.test(relativ)) {
      melde('Datei ist kein unterstütztes Bildformat');
    } else {
      bilder.set(relativ, datei);
      t.href = adresse(relativ);
    }
  }
}

const platzhalter = (nummer) => `<!--diagramm-${nummer}-->`;

// Erzeugt den Rumpf eines Kapitels; Links und IDs unterscheiden sich je nach Ausgabe.
function rumpf(k, ausgabe) {
  const praefix = ausgabe === 'druck' ? `${k.praefix}-` : '';
  for (const { token, anker } of k.anker) token.id = praefix + anker;
  for (const link of k.links) link.token.href = link[ausgabe];
  // Der Renderer füllt die Liste bei jedem Durchlauf neu.
  k.diagramme.length = 0;
  return rahmeTabellen(k.marked.parser(ausgabe === 'druck' && k.datei === UEBERSICHT ? ohneTitelUndKapitelliste(k.tokens) : k.tokens));
}

// Auf schmalen Bildschirmen rollt nur die Tabelle quer und ist dafür per Tastatur erreichbar.
// Text „<table>“ im Markdown ist maskiert und rohes HTML verboten, daher treffen die Muster nur echte Tabellen.
const rahmeTabellen = (html) => html
  .replaceAll('<table>', '<div class="tabelle" role="group" aria-label="Tabelle" tabindex="0"><table>')
  .replaceAll('</table>', '</table></div>')
  .replace(/<td([^>]*)>(?=\d{4}-\d{2}-\d{2}<\/td>)/g, '<td class="datum"$1>');

// Im Druck stehen Titel und Verzeichnis schon auf der Titelseite; der übrige Text der Übersicht bleibt.
function ohneTitelUndKapitelliste(tokens) {
  const titel = tokens.find((t) => t.type === 'heading' && t.depth === 1);
  const start = kapitelUeberschrift(tokens);
  const liste = tokens.slice(start + 1).find((t) => t.type === 'list');
  return tokens.filter((t) => t !== titel && t !== tokens[start] && t !== liste);
}

// Sprungziele für die im Druck ausgelassenen Überschriften der Übersicht.
function ersatzziele(uebersicht) {
  const titel = uebersicht.tokens.find((t) => t.type === 'heading' && t.depth === 1);
  const kapitelliste = uebersicht.tokens[kapitelUeberschrift(uebersicht.tokens)];
  const id = (token) => {
    const treffer = uebersicht.anker.find((a) => a.token === token);
    return treffer ? ` id="${maskiere(`${uebersicht.praefix}-${treffer.anker}`)}"` : '';
  };
  return { titel: id(titel), verzeichnis: id(kapitelliste) };
}

async function rendereDiagramme(browser, kapitel) {
  let anzahl = 0;
  for (const k of kapitel) {
    k.seite = rumpf(k, 'seite');
    k.druck = rumpf(k, 'druck');
    anzahl += k.diagramme.length;
  }
  if (!anzahl) return;
  const seite = await browser.newPage();
  const fehler = [];
  try {
    // mermaid ist fremder Code mit vielen Abhängigkeiten und bekommt deshalb kein Netzwerk.
    await seite.route('**/*', (route) => route.abort());
    // Ein Skriptfehler beim Laden bliebe sonst stumm und zeigte sich erst als irreführender Folgefehler.
    const ladefehler = [];
    seite.on('pageerror', (e) => ladefehler.push(e.message));
    await seite.addScriptTag({ path: MERMAID });
    if (!(await seite.evaluate(() => Boolean(globalThis.mermaid)))) {
      throw new Error(`mermaid ließ sich im Browser nicht laden: ${ladefehler.join('; ') || 'keine Fehlermeldung'}`);
    }
    await seite.evaluate((einstellungen) => {
      globalThis.mermaid.initialize(einstellungen);
    }, MERMAID_EINSTELLUNGEN);
    for (const k of kapitel) {
      for (const [nummer, quelltext] of k.diagramme.entries()) {
        const { svg, titel, meldung } = await seite.evaluate(rendereImBrowser, [diagrammId(k, nummer), quelltext, MIN_MASSSTAB_BILDSCHIRM]);
        if (meldung) {
          fehler.push(`${k.datei}: Diagramm ${nummer + 1}: ${meldung}`);
          continue;
        }
        // Ersetzungsfunktion statt Text, damit „$“ im SVG nicht als Muster gilt.
        // Die Figur kann am Bildschirm quer rollen und ist deshalb per Tastatur erreichbar und benannt.
        const figur = () => `<figure class="diagramm" tabindex="0" aria-label="Diagramm: ${maskiere(titel)}">${svg}</figure>\n`;
        k.seite = k.seite.replace(platzhalter(nummer), figur);
        k.druck = k.druck.replace(platzhalter(nummer), figur);
      }
    }
  } finally {
    await seite.close();
  }
  if (fehler.length) abbrechen(fehler);
}

const diagrammId = (k, nummer) => `${k.praefix}_diagramm_${nummer}`;

// Läuft im Browser. Externe Bilder in einem Diagramm blieben wegen der CSP unsichtbar und sind daher ein Fehler.
async function rendereImBrowser([id, quelltext, minMassstab]) {
  try {
    const { svg } = await globalThis.mermaid.render(id, quelltext);
    const vorlage = document.createElement('template');
    vorlage.innerHTML = svg;
    const fremd = [...vorlage.content.querySelectorAll('img, image')]
      .map((b) => b.getAttribute('src') ?? b.getAttribute('href') ?? b.getAttribute('xlink:href'))
      .find((q) => q && !q.startsWith('data:'));
    if (fremd) return { meldung: `Bild von außerhalb ist nicht erlaubt: ${fremd}` };
    // Links im SVG würden weder geprüft noch auf die HTML-Seiten umgeschrieben; sie gehören in den Text.
    const link = vorlage.content.querySelector('a');
    if (link) return { meldung: `Link im Diagramm ist nicht erlaubt: ${link.getAttribute('href') ?? link.getAttribute('xlink:href')}` };
    // Mermaid schreibt accTitle und accDescr als <title> und <desc> und verweist darauf.
    const bild = vorlage.content.querySelector('svg');
    const text = (attribut) => vorlage.content.getElementById(bild.getAttribute(attribut))?.textContent.trim();
    const titel = text('aria-labelledby');
    const fehlend = [!titel && 'accTitle', !text('aria-describedby') && 'accDescr'].filter(Boolean);
    if (fehlend.length) return { meldung: `Textbeschreibung fehlt: ${fehlend.join(' und ')}` };
    // Als Bild mit Name und Beschreibung, statt jedes Textstück einzeln vorzulesen.
    bild.setAttribute('role', 'img');
    bild.removeAttribute('aria-roledescription');
    // Die CSS-Variable wirkt nur am Bildschirm, der Druck passt das Diagramm immer ein.
    const breite = Number(bild.getAttribute('viewBox')?.split(/[\s,]+/)[2]) || 0;
    bild.style.setProperty('--mindestbreite', `${Math.round(breite * minMassstab)}px`);
    return { svg: vorlage.innerHTML, titel };
  } catch (fehler) {
    return { meldung: fehler.message };
  }
}

function navigation(kapitel, i) {
  const link = (k, zusatz = '', text = k.titel) => `<a${zusatz} href="${adresse(`${k.name}.html`)}">${maskiere(text)}</a>`;
  const alle = kapitel.map((k, j) => `<li>${link(k, j === i ? ' aria-current="page"' : '')}</li>`).join('\n');
  const vorher = kapitel[i - 1];
  const nachher = kapitel[i + 1];
  return {
    oben: `<nav aria-label="Kapitel">\n<ul>\n${alle}\n</ul>\n</nav>\n`,
    unten: `<nav class="blaettern" aria-label="Blättern">
${vorher ? link(vorher, ' rel="prev"', `Zurück: ${vorher.titel}`) : ''}
${nachher ? link(nachher, ' rel="next"', `Weiter: ${nachher.titel}`) : ''}
</nav>\n`,
  };
}

async function schreibeSeiten(kapitel, ordner) {
  await copyFile(STYLE, path.join(ordner, 'style.css'));
  for (const [i, k] of kapitel.entries()) {
    const { oben, unten } = navigation(kapitel, i);
    const kopf = `<a class="sprunglink" href="#${INHALT_ID}">Zum Inhalt springen</a>\n${oben}`;
    await writeFile(path.join(ordner, `${k.name}.html`), seite(k.titel, `<main id="${INHALT_ID}" tabindex="-1">\n${k.seite}</main>\n${unten}`, kopf));
  }
}

async function schreibePdf(browser, kapitel, ordner) {
  const druck = path.join(ordner, 'druck.html');
  const titel = kapitel[0].titel;
  const verzeichnis = kapitel.map((k) => `<li><a href="#${k.praefix}">${maskiere(k.titel)}</a></li>`).join('\n');
  // Ohne Leerraum, damit eine leere Übersicht für CSS „:empty“ ist und keine leere Seite erzeugt.
  const inhalt = kapitel.map((k) => `<section class="kapitel" id="${k.praefix}">${k.druck.trim()}</section>`).join('\n');
  const ziele = ersatzziele(kapitel[0]);
  await writeFile(druck, seite(titel, `<main>
<section class="titelseite">
<h1${ziele.titel}>${maskiere(titel)}</h1>
<nav aria-label="Inhaltsverzeichnis"${ziele.verzeichnis}>
<h2>Inhalt</h2>
<ol>
${verzeichnis}
</ol>
</nav>
</section>
${inhalt}
</main>`));
  const s = await browser.newPage({ viewport: { width: A4_INHALT_PX, height: 1000 } });
  try {
    await s.emulateMedia({ media: 'print' });
    await s.goto(pathToFileURL(druck).href);
    await pruefeSchriftgroessen(s, kapitel);
    await s.pdf({ path: path.join(ordner, 'praesentation.pdf'), format: 'A4', preferCSSPageSize: true, printBackground: true, tagged: true, outline: true });
  } finally {
    await s.close();
  }
}

// Misst im Drucklayout, wie klein die Beschriftungen nach dem Einpassen auf die Seite werden.
async function pruefeSchriftgroessen(s, kapitel) {
  const gemessen = new Map(await s.evaluate(() => [...document.querySelectorAll('figure.diagramm > svg')].map((svg) => {
    // Beschriftungen stehen je nach Diagrammart in SVG-Text oder in HTML innerhalb von foreignObject.
    // Die kleinen Schrittnummern in Sequenzdiagrammen sind bewusst kleiner und nicht sinntragend.
    const groessen = [...svg.querySelectorAll('*')]
      .filter((e) => !e.closest('style, title, desc, defs, marker, symbol, .sequenceNumber'))
      .filter((e) => [...e.childNodes].some((c) => c.nodeType === Node.TEXT_NODE && c.textContent.trim()))
      .map((e) => parseFloat(getComputedStyle(e).fontSize) * (e.closest('foreignObject') ?? e).getScreenCTM().a);
    // CSS-Pixel in Punkt.
    return [svg.id, groessen.length ? Math.min(...groessen) * 0.75 : null];
  })));
  const fehler = [];
  for (const k of kapitel) {
    for (const nummer of k.diagramme.keys()) {
      const punkt = gemessen.get(diagrammId(k, nummer));
      if (punkt !== null && !(punkt >= MIN_SCHRIFT_PT)) {
        const groesse = punkt?.toFixed(1).replace('.', ',') ?? 'unbekannt';
        fehler.push(`${k.datei}: Diagramm ${nummer + 1}: Schrift auf A4 nur ${groesse} pt, nötig sind ${MIN_SCHRIFT_PT} pt. Diagramm schmaler oder kürzer aufbauen.`);
      }
    }
  }
  if (fehler.length) abbrechen(fehler);
}

const maskiere = (text) => text.replace(/[&<>"]/g, (z) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[z]);

function seite(titel, inhalt, kopf = '') {
  return `<!doctype html>
<html lang="de">
<head>
<meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="${CSP}">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${maskiere(titel)}</title>
<link rel="stylesheet" href="style.css">
</head>
<body>
${kopf}${inhalt}
</body>
</html>
`;
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const [quelle = path.join(WURZEL, 'docs/praesentation'), ziel = path.join(WURZEL, 'dist/praesentation')] = process.argv.slice(2);
  // Der Browser startet erst bei Bedarf: Fehler in den Quellen werden so sofort gemeldet.
  let start;
  const browser = { newPage: async (optionen) => (await (start ??= starteBrowser())).newPage(optionen) };
  try {
    await exportiere({ quelle, ziel, browser });
    console.log(`Export fertig: ${ziel}`);
  } catch (fehler) {
    console.error(fehler.message);
    process.exitCode = 1;
  } finally {
    await start?.then((b) => b.close(), () => {});
  }
}
