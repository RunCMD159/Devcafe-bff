// Generates HTML pages without JavaScript and a PDF from Markdown chapters.
// Order and scope are determined by the list under „## Kapitel“ in the README.md of the source folder.
// Usage: node export.mjs [sourceDir] [targetDir]
import { createHash } from 'node:crypto';
import { createReadStream } from 'node:fs';
import { chmod, copyFile, lstat, mkdir, mkdtemp, readdir, readFile, realpath, rename, rm, stat, writeFile } from 'node:fs/promises';
import { createRequire } from 'node:module';
import path from 'node:path';
import { pipeline } from 'node:stream/promises';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { Marked, Parser } from 'marked';
import { chromium } from 'playwright-core';

const ROOT = path.resolve(import.meta.dirname, '../..');
const STYLE = path.join(import.meta.dirname, 'style.css');
const MERMAID = path.join(path.dirname(createRequire(import.meta.url).resolve('mermaid')), 'mermaid.min.js');

// Narrow columns with wrapping and a larger font, so flows stay readable on A4 and on a projector.
const MERMAID_SETTINGS = {
  startOnLoad: false,
  securityLevel: 'strict',
  theme: 'neutral',
  fontFamily: 'sans-serif',
  sequence: {
    wrap: true, mirrorActors: false, width: 130, actorMargin: 30, messageMargin: 25, diagramMarginX: 10,
    actorFontSize: 16, messageFontSize: 16, noteFontSize: 16,
  },
};

// Content width of A4 with 15 mm margin in CSS pixels (96 dpi); must match @page in style.css.
const A4_CONTENT_PX = Math.round(((210 - 2 * 15) / 25.4) * 96);
// Below this a diagram is no longer readable on paper. Nobody notices that during export, so it aborts.
const MIN_FONT_PT = 8;
// Mermaid writes text at about 16 px. A diagram may shrink this far on screen (gives 12 px),
// below that its figure scrolls sideways instead.
const MIN_SCREEN_SCALE = 0.75;
// The dot never occurs in a heading anchor, so the ID is never duplicated.
const CONTENT_ID = 'main.content';

// Marks a folder as our own output; only such folders are replaced.
const MARKER = '.presentation-export';
const OVERVIEW = 'README.md';
const IMAGE_EXTENSION = /\.(png|jpe?g|gif|svg|webp|avif)$/i;
// Pages are opened as files. Chromium then also treats files next to the page as 'self';
// 'unsafe-inline' is only needed for the styles that mermaid writes into its SVGs.
const CSP = "default-src 'none'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; base-uri 'none'; form-action 'none'";

// playwright-core does not visibly verify the integrity of the browser download, hence our own checksums.
// Recompute on every playwright-core update and compare with the download from
// storage.googleapis.com/chrome-for-testing-public/<version>/.
// As of: Chrome Headless Shell 161.0.8219.4 (playwright-core 1.66.1)
const BROWSER_SHA256 = {
  'linux-x64': 'f97d08df3502f909fdcaec1d608ae12b3e0e9b461aa9414e6335a43aa1c764ad',
};

export async function verifyBrowser(file, platform = `${process.platform}-${process.arch}`) {
  const expected = BROWSER_SHA256[platform];
  if (!expected) throw new Error(`Für den Browser ist keine Prüfsumme hinterlegt: ${platform}`);
  const hash = createHash('sha256');
  await pipeline(createReadStream(file), hash);
  if (hash.digest('hex') !== expected) throw new Error(`Prüfsumme des Browsers stimmt nicht: ${file}`);
}

export async function launchBrowser() {
  // The path of the full Chromium is fixed; we launch the smaller headless shell of the same revision.
  const file = await findHeadlessShell();
  await verifyBrowser(file);
  // Sandbox explicitly on: third-party code (mermaid) runs in the browser.
  return chromium.launch({ executablePath: file, chromiumSandbox: true });
}

async function findHeadlessShell() {
  const full = chromium.executablePath();
  const [, cache, revision] = full.match(/^(.*)[\\/]chromium(?:_headless_shell)?-(\d+)[\\/]/) ?? [];
  if (!cache) throw new Error(`Unerwarteter Browser-Pfad: ${full}`);
  const folder = path.join(cache, `chromium_headless_shell-${revision}`);
  const files = await readdir(folder, { recursive: true }).catch(() => []);
  const match = files.find((f) => /^chrome-headless-shell(\.exe)?$/.test(path.basename(f)) && path.dirname(f) !== '.');
  if (!match) throw new Error('Browser fehlt. Bitte zuerst „pnpm run install:browser“ ausführen.');
  return path.join(folder, match);
}

export async function exportPresentation({ source, target, browser, keepPrintDocument = false }) {
  target = path.resolve(target);
  await checkTarget(target);
  const { chapters, images } = await readSource(source);
  await renderDiagrams(browser, chapters);

  await mkdir(path.dirname(target), { recursive: true });
  // Sibling folder, so the final rename stays on the same file system.
  const fresh = await mkdtemp(`${target}.new-`);
  try {
    await chmod(fresh, 0o755);
    await writePages(chapters, fresh);
    for (const [relative, file] of images) {
      await mkdir(path.dirname(path.join(fresh, relative)), { recursive: true });
      await copyFile(file, path.join(fresh, relative));
    }
    await writePdf(browser, chapters, fresh);
    if (!keepPrintDocument) await rm(path.join(fresh, 'print.html'));
    await writeFile(path.join(fresh, MARKER), 'Von export.mjs erzeugt. Der Ordner wird beim nächsten Export ersetzt.\n');
    await replaceTarget(target, fresh);
  } finally {
    await rm(fresh, { recursive: true, force: true });
  }
}

// Protects against deleting other people's files through a wrongly specified target folder.
async function checkTarget(target) {
  const info = await lstat(target).catch((error) => {
    if (error.code === 'ENOENT') return null;
    throw error;
  });
  if (!info) return;
  if (info.isDirectory()) {
    const entries = await readdir(target);
    if (entries.length === 0 || entries.includes(MARKER)) return;
  }
  throw new Error(`Zielordner enthält fremden Inhalt und wird nicht ersetzt: ${target}`);
}

async function replaceTarget(target, fresh) {
  // Check again: the folder may have changed during the export.
  await checkTarget(target);
  const old = `${fresh}.old`;
  const existed = await rename(target, old).then(() => true, (error) => {
    if (error.code === 'ENOENT') return false;
    throw error;
  });
  try {
    await rename(fresh, target);
  } catch (error) {
    if (existed) await rename(old, target);
    throw error;
  }
  await rm(old, { recursive: true, force: true });
}

// Reads all chapters and collects every error, so one run names all places.
async function readSource(source) {
  const errors = [];
  const present = (await readdir(source, { withFileTypes: true }))
    .filter((e) => !e.isDirectory() && e.name.endsWith('.md'))
    .map((e) => e.name)
    .sort();
  if (!present.includes(OVERVIEW)) abort([`${OVERVIEW}: fehlt im Quellordner ${source}`]);

  const overview = await readChapter(source, OVERVIEW);
  const list = readChapterList(overview.tokens, errors);
  const chapters = [overview];
  for (const file of list) {
    if (!present.includes(file)) errors.push(`${file}: steht in der Kapitelliste, fehlt aber im Quellordner`);
    else chapters.push(await readChapter(source, file));
  }
  for (const file of present) {
    if (file !== OVERVIEW && !list.includes(file)) errors.push(`${file}: steht nicht in der Kapitelliste der ${OVERVIEW}`);
  }

  chapters.forEach((c, i) => {
    c.prefix = `c${i}`;
    checkHtml(c, errors);
    assignAnchors(c, errors);
  });
  const images = new Map();
  for (const c of chapters) {
    checkLinks(c, chapters, list, errors);
    await checkImages(c, source, images, errors);
  }
  if (errors.length) abort(errors);
  return { chapters, images };
}

function abort(errors) {
  // Every message stays on one line that starts with the file name.
  throw new Error(errors.map((e) => e.replace(/\s*\n\s*/g, ' ')).join('\n'));
}

const isDiagram = (token) => token.lang?.split(/\s/)[0] === 'mermaid';

async function readChapter(source, file) {
  const markdown = await readFile(path.join(source, file), 'utf8');
  const diagrams = [];
  const marked = new Marked({
    renderer: {
      code(token) {
        if (!isDiagram(token)) return false;
        diagrams.push(token.text);
        return placeholder(diagrams.length - 1);
      },
      heading({ tokens, depth, id }) {
        return `<h${depth} id="${escapeHtml(id)}">${this.parser.parseInline(tokens)}</h${depth}>\n`;
      },
    },
  });
  const name = file === OVERVIEW ? 'index' : path.basename(file, '.md');
  return { file, name, marked, tokens: marked.lexer(markdown), diagrams };
}

// All tokens of one type in document order, including those in lists and tables.
function collect(tokens, type) {
  const matches = [];
  new Marked().walkTokens(tokens, (t) => {
    if (t.type === type) matches.push(t);
  });
  return matches;
}

const chapterHeadingIndex = (tokens) => tokens.findIndex((t) => t.type === 'heading' && t.depth === 2 && t.text.trim() === 'Kapitel');

function readChapterList(tokens, errors) {
  const start = chapterHeadingIndex(tokens);
  const after = start < 0 ? [] : tokens.slice(start + 1);
  const end = after.findIndex((t) => t.type === 'heading');
  const list = after.slice(0, end < 0 ? after.length : end).find((t) => t.type === 'list');
  if (!list) {
    errors.push(`${OVERVIEW}: unter „## Kapitel“ fehlt die Liste der Kapitel`);
    return [];
  }
  // Print leaves the list out; a diagram inside it would be lost and shift the numbers of the others.
  if (collect([list], 'code').some(isDiagram)) errors.push(`${OVERVIEW}: Diagramm innerhalb der Kapitelliste ist nicht erlaubt`);
  const files = [];
  for (const item of list.items) {
    const link = collect([item], 'link')[0];
    const file = link ? decode(link.href).replace(/^\.\//, '') : '';
    // „index“ and „print“ are reserved for generated pages.
    if (!/^[^/\\#?:]+\.md$/.test(file) || /^(README|index|print)\.md$/i.test(file)) {
      errors.push(`${OVERVIEW}: Eintrag der Kapitelliste ist kein Link auf ein Kapitel: ${item.text.trim()}`);
    } else if (files.includes(file)) {
      errors.push(`${OVERVIEW}: Kapitel doppelt in der Liste: ${file}`);
    } else {
      files.push(file);
    }
  }
  return files;
}

// Raw HTML could smuggle in scripts or external sources; only comments are silently removed.
function checkHtml(c, errors) {
  for (const t of collect(c.tokens, 'html')) {
    if (!/^(\s*<!--(?:(?!-->)[\s\S])*-->)+\s*$/.test(t.raw)) errors.push(`${c.file}: rohes HTML ist nicht erlaubt: ${t.raw.trim()}`);
    t.text = '';
  }
}

// IDs as on Git platforms, so the same jump targets work there too.
function assignAnchors(c, errors) {
  const taken = new Set();
  c.anchors = [];
  for (const t of collect(c.tokens, 'heading')) {
    const text = plainText(t.tokens, (code) => errors.push(`${c.file}: unbekannter Zeichencode in Überschrift: ${code}`));
    const base = text.toLowerCase().replace(/[^\p{L}\p{M}\p{N}\p{Pc} -]/gu, '').replace(/ /g, '-');
    let anchor = base;
    for (let n = 1; taken.has(anchor); n++) anchor = `${base}-${n}`;
    taken.add(anchor);
    c.anchors.push({ token: t, anchor });
    if (t.depth === 1) c.title ??= text;
  }
  c.title ??= c.name;
}

// Common names only; others are reported instead of ending up as raw text in titles and anchors.
const ENTITIES = {
  amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: '\u00a0', shy: '\u00ad', ndash: '–', mdash: '—', hellip: '…',
  bdquo: '„', ldquo: '“', rdquo: '”', rarr: '→', auml: 'ä', ouml: 'ö', uuml: 'ü', Auml: 'Ä', Ouml: 'Ö', Uuml: 'Ü', szlig: 'ß',
};
const plainText = (tokens, reportUnknown) => Parser.parseInline(tokens)
  .replace(/<[^>]*>/g, '')
  .replace(/&(?:#(\d+)|#x([\da-f]+)|([a-z][a-z\d]*));/gi, (code, decimal, hex, name) => {
    const number = decimal ? Number(decimal) : parseInt(hex, 16);
    const char = name ? ENTITIES[name] : number <= 0x10ffff && String.fromCodePoint(number);
    if (!char) reportUnknown(code);
    return char || code;
  })
  .trim();

function decode(text) {
  try {
    return decodeURIComponent(text);
  } catch {
    return text;
  }
}

const toUrl = (relative) => relative.split('/').map(encodeURIComponent).join('/');
const hasScheme = (href) => /^([a-z][a-z0-9+.-]*:|\/\/)/i.test(href);

// Records for each link the target for the single pages and for the combined print document.
function checkLinks(c, chapters, list, errors) {
  c.links = [];
  for (const t of collect(c.tokens, 'link')) {
    if (/^(https?|mailto):/i.test(t.href)) continue;
    const report = () => errors.push(`${c.file}: Link ohne gültiges Ziel: ${t.href}`);
    if (!t.href) {
      report();
      continue;
    }
    const [, linkPath, anchor] = t.href.match(/^([^#]*)(?:#(.*))?$/s);
    const file = linkPath ? path.posix.normalize(decode(linkPath)) : c.file;
    const targetChapter = hasScheme(t.href) ? undefined : chapters.find((other) => other.file === file);
    if (!targetChapter) {
      // A listed but missing chapter has already been reported.
      if (hasScheme(t.href) || !list.includes(file)) report();
      continue;
    }
    const fragment = anchor ? decode(anchor) : '';
    if (fragment && !targetChapter.anchors.some((a) => a.anchor === fragment)) {
      report();
      continue;
    }
    const pageAnchor = fragment ? `#${fragment}` : '';
    c.links.push({
      token: t,
      page: linkPath ? `${toUrl(`${targetChapter.name}.html`)}${pageAnchor}` : pageAnchor || '#',
      print: `#${targetChapter.prefix}${fragment ? `-${fragment}` : ''}`,
    });
  }
}

async function checkImages(c, source, images, errors) {
  const root = await realpath(source);
  for (const t of collect(c.tokens, 'image')) {
    const report = (reason) => errors.push(`${c.file}: ${reason}: ${t.href}`);
    if (hasScheme(t.href)) {
      report('Bild von außerhalb ist nicht erlaubt');
      continue;
    }
    const relative = path.posix.normalize(decode(t.href));
    const file = await realpath(path.join(root, relative)).catch(() => null);
    if (path.posix.isAbsolute(relative) || relative.startsWith('../') || (file && !file.startsWith(root + path.sep))) {
      report('Bild liegt außerhalb des Quellordners');
    } else if (!file || !(await stat(file)).isFile()) {
      report('Bild fehlt');
    } else if (!IMAGE_EXTENSION.test(relative)) {
      report('Datei ist kein unterstütztes Bildformat');
    } else {
      images.set(relative, file);
      t.href = toUrl(relative);
    }
  }
}

const placeholder = (number) => `<!--diagram-${number}-->`;

// Generates the body of a chapter; links and IDs differ depending on the output.
function renderBody(c, output) {
  const prefix = output === 'print' ? `${c.prefix}-` : '';
  for (const { token, anchor } of c.anchors) token.id = prefix + anchor;
  for (const link of c.links) link.token.href = link[output];
  // The renderer refills the list on every pass.
  c.diagrams.length = 0;
  return frameTables(c.marked.parser(output === 'print' && c.file === OVERVIEW ? withoutTitleAndChapterList(c.tokens) : c.tokens));
}

// On narrow screens only the table scrolls sideways and is reachable by keyboard for that.
// The text „<table>“ in Markdown is escaped and raw HTML is forbidden, so the patterns only hit real tables.
const frameTables = (html) => html
  .replaceAll('<table>', '<div class="table-frame" role="group" aria-label="Tabelle" tabindex="0"><table>')
  .replaceAll('</table>', '</table></div>')
  .replace(/<td([^>]*)>(?=\d{4}-\d{2}-\d{2}<\/td>)/g, '<td class="date"$1>');

// In print, title and table of contents are already on the title page; the rest of the overview text stays.
function withoutTitleAndChapterList(tokens) {
  const title = tokens.find((t) => t.type === 'heading' && t.depth === 1);
  const start = chapterHeadingIndex(tokens);
  const list = tokens.slice(start + 1).find((t) => t.type === 'list');
  return tokens.filter((t) => t !== title && t !== tokens[start] && t !== list);
}

// Jump targets for the overview headings that are left out in print.
function substituteTargets(overview) {
  const title = overview.tokens.find((t) => t.type === 'heading' && t.depth === 1);
  const chapterList = overview.tokens[chapterHeadingIndex(overview.tokens)];
  const id = (token) => {
    const match = overview.anchors.find((a) => a.token === token);
    return match ? ` id="${escapeHtml(`${overview.prefix}-${match.anchor}`)}"` : '';
  };
  return { title: id(title), contents: id(chapterList) };
}

async function renderDiagrams(browser, chapters) {
  let count = 0;
  for (const c of chapters) {
    c.page = renderBody(c, 'page');
    c.print = renderBody(c, 'print');
    count += c.diagrams.length;
  }
  if (!count) return;
  const page = await browser.newPage();
  const errors = [];
  try {
    // mermaid is third-party code with many dependencies and therefore gets no network.
    await page.route('**/*', (route) => route.abort());
    // A script error while loading would otherwise stay silent and only show up as a misleading follow-up error.
    const loadErrors = [];
    page.on('pageerror', (e) => loadErrors.push(e.message));
    await page.addScriptTag({ path: MERMAID });
    if (!(await page.evaluate(() => Boolean(globalThis.mermaid)))) {
      throw new Error(`mermaid ließ sich im Browser nicht laden: ${loadErrors.join('; ') || 'keine Fehlermeldung'}`);
    }
    await page.evaluate((settings) => {
      globalThis.mermaid.initialize(settings);
    }, MERMAID_SETTINGS);
    for (const c of chapters) {
      for (const [number, code] of c.diagrams.entries()) {
        const { svg, title, message } = await page.evaluate(renderInBrowser, [diagramId(c, number), code, MIN_SCREEN_SCALE]);
        if (message) {
          errors.push(`${c.file}: Diagramm ${number + 1}: ${message}`);
          continue;
        }
        // Replacer function instead of a string, so that „$“ in the SVG is not treated as a pattern.
        // The figure can scroll sideways on screen and is therefore keyboard reachable and named.
        const figure = () => `<figure class="diagram" tabindex="0" aria-label="Diagramm: ${escapeHtml(title)}">${svg}</figure>\n`;
        c.page = c.page.replace(placeholder(number), figure);
        c.print = c.print.replace(placeholder(number), figure);
      }
    }
  } finally {
    await page.close();
  }
  if (errors.length) abort(errors);
}

const diagramId = (c, number) => `${c.prefix}_diagram_${number}`;

// Runs in the browser. External images in a diagram would stay invisible due to the CSP and are therefore an error.
async function renderInBrowser([id, code, minScale]) {
  try {
    const { svg } = await globalThis.mermaid.render(id, code);
    const template = document.createElement('template');
    template.innerHTML = svg;
    const external = [...template.content.querySelectorAll('img, image')]
      .map((i) => i.getAttribute('src') ?? i.getAttribute('href') ?? i.getAttribute('xlink:href'))
      .find((src) => src && !src.startsWith('data:'));
    if (external) return { message: `Bild von außerhalb ist nicht erlaubt: ${external}` };
    // Links in the SVG would be neither checked nor rewritten to the HTML pages; they belong in the text.
    const link = template.content.querySelector('a');
    if (link) return { message: `Link im Diagramm ist nicht erlaubt: ${link.getAttribute('href') ?? link.getAttribute('xlink:href')}` };
    // Mermaid writes accTitle and accDescr as <title> and <desc> and references them.
    const image = template.content.querySelector('svg');
    const text = (attribute) => template.content.getElementById(image.getAttribute(attribute))?.textContent.trim();
    const title = text('aria-labelledby');
    const missing = [!title && 'accTitle', !text('aria-describedby') && 'accDescr'].filter(Boolean);
    if (missing.length) return { message: `Textbeschreibung fehlt: ${missing.join(' und ')}` };
    // As an image with name and description, instead of reading out every piece of text.
    image.setAttribute('role', 'img');
    image.removeAttribute('aria-roledescription');
    // The CSS variable only affects the screen, print always fits the diagram.
    const width = Number(image.getAttribute('viewBox')?.split(/[\s,]+/)[2]) || 0;
    image.style.setProperty('--min-width', `${Math.round(width * minScale)}px`);
    return { svg: template.innerHTML, title };
  } catch (error) {
    return { message: error.message };
  }
}

function navigation(chapters, i) {
  const link = (c, extra = '', text = c.title) => `<a${extra} href="${toUrl(`${c.name}.html`)}">${escapeHtml(text)}</a>`;
  const all = chapters.map((c, j) => `<li>${link(c, j === i ? ' aria-current="page"' : '')}</li>`).join('\n');
  const previous = chapters[i - 1];
  const next = chapters[i + 1];
  return {
    top: `<nav aria-label="Kapitel">\n<ul>\n${all}\n</ul>\n</nav>\n`,
    bottom: `<nav class="pager" aria-label="Blättern">
${previous ? link(previous, ' rel="prev"', `Zurück: ${previous.title}`) : ''}
${next ? link(next, ' rel="next"', `Weiter: ${next.title}`) : ''}
</nav>\n`,
  };
}

async function writePages(chapters, folder) {
  await copyFile(STYLE, path.join(folder, 'style.css'));
  for (const [i, c] of chapters.entries()) {
    const { top, bottom } = navigation(chapters, i);
    const header = `<a class="skip-link" href="#${CONTENT_ID}">Zum Inhalt springen</a>\n${top}`;
    await writeFile(path.join(folder, `${c.name}.html`), htmlDocument(c.title, `<main id="${CONTENT_ID}" tabindex="-1">\n${c.page}</main>\n${bottom}`, header));
  }
}

async function writePdf(browser, chapters, folder) {
  const printFile = path.join(folder, 'print.html');
  const title = chapters[0].title;
  const contents = chapters.map((c) => `<li><a href="#${c.prefix}">${escapeHtml(c.title)}</a></li>`).join('\n');
  // No whitespace, so an empty overview is „:empty“ for CSS and does not produce a blank page.
  const body = chapters.map((c) => `<section class="chapter" id="${c.prefix}">${c.print.trim()}</section>`).join('\n');
  const targets = substituteTargets(chapters[0]);
  await writeFile(printFile, htmlDocument(title, `<main>
<section class="title-page">
<h1${targets.title}>${escapeHtml(title)}</h1>
<nav aria-label="Inhaltsverzeichnis"${targets.contents}>
<h2>Inhalt</h2>
<ol>
${contents}
</ol>
</nav>
</section>
${body}
</main>`));
  const page = await browser.newPage({ viewport: { width: A4_CONTENT_PX, height: 1000 } });
  try {
    await page.emulateMedia({ media: 'print' });
    await page.goto(pathToFileURL(printFile).href);
    await checkFontSizes(page, chapters);
    await page.pdf({ path: path.join(folder, 'presentation.pdf'), format: 'A4', preferCSSPageSize: true, printBackground: true, tagged: true, outline: true });
  } finally {
    await page.close();
  }
}

// Measures in the print layout how small the labels become after fitting to the page.
async function checkFontSizes(page, chapters) {
  const measured = new Map(await page.evaluate(() => [...document.querySelectorAll('figure.diagram > svg')].map((svg) => {
    // Depending on the diagram type, labels are SVG text or HTML inside foreignObject.
    // The small step numbers in sequence diagrams are deliberately smaller and carry no meaning.
    const sizes = [...svg.querySelectorAll('*')]
      .filter((e) => !e.closest('style, title, desc, defs, marker, symbol, .sequenceNumber'))
      .filter((e) => [...e.childNodes].some((n) => n.nodeType === Node.TEXT_NODE && n.textContent.trim()))
      .map((e) => parseFloat(getComputedStyle(e).fontSize) * (e.closest('foreignObject') ?? e).getScreenCTM().a);
    // CSS pixels to points.
    return [svg.id, sizes.length ? Math.min(...sizes) * 0.75 : null];
  })));
  const errors = [];
  for (const c of chapters) {
    for (const number of c.diagrams.keys()) {
      const points = measured.get(diagramId(c, number));
      if (points !== null && !(points >= MIN_FONT_PT)) {
        const size = points?.toFixed(1).replace('.', ',') ?? 'unbekannt';
        errors.push(`${c.file}: Diagramm ${number + 1}: Schrift auf A4 nur ${size} pt, nötig sind ${MIN_FONT_PT} pt. Diagramm schmaler oder kürzer aufbauen.`);
      }
    }
  }
  if (errors.length) abort(errors);
}

const escapeHtml = (text) => text.replace(/[&<>"]/g, (ch) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[ch]);

function htmlDocument(title, content, header = '') {
  return `<!doctype html>
<html lang="de">
<head>
<meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="${CSP}">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${escapeHtml(title)}</title>
<link rel="stylesheet" href="style.css">
</head>
<body>
${header}${content}
</body>
</html>
`;
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const [source = path.join(ROOT, 'docs/praesentation'), target = path.join(ROOT, 'dist/presentation')] = process.argv.slice(2);
  // The browser only starts when needed: errors in the sources are reported immediately that way.
  let launch;
  const browser = { newPage: async (options) => (await (launch ??= launchBrowser())).newPage(options) };
  try {
    await exportPresentation({ source, target, browser });
    console.log(`Export fertig: ${target}`);
  } catch (error) {
    console.error(error.message);
    process.exitCode = 1;
  } finally {
    await launch?.then((b) => b.close(), () => {});
  }
}
