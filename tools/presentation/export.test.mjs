import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdir, mkdtemp, readdir, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { after, before, describe, it } from 'node:test';
import { pathToFileURL } from 'node:url';
import { exportPresentation, launchBrowser, verifyBrowser } from './export.mjs';

const testSource = (name) => path.join(import.meta.dirname, 'test-sources', name);
const SCRIPT = path.join(import.meta.dirname, 'export.mjs');
const A4_POINTS = { width: 595, height: 842 };
const A4_CONTENT_PX = Math.round(((210 - 2 * 15) / 25.4) * 96);
const MIN_FONT_PT = 8;
const A4_CONTENT_HEIGHT_PX = Math.floor(((297 - 2 * 15) / 25.4) * 96);
const MIN_SCREEN_FONT_PX = 12;
const AXE = path.join(import.meta.dirname, 'node_modules/axe-core/axe.min.js');
const WCAG = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'];
// 640 px corresponds to 1280 px at 200 % zoom.
const NARROW = [320, 640];

// One browser for the whole file: every start costs seconds on weak machines.
let browser;
let browserLaunch;
let workDir;

before(async () => {
  workDir = await mkdtemp(path.join(tmpdir(), 'presentation-test-'));
  browserLaunch = launchBrowser();
  browser = await browserLaunch;
});

after(async () => {
  // If all tests are filtered out, this runs before the launch has finished; otherwise the browser would stay open.
  await (await browserLaunch?.catch(() => null))?.close();
  if (workDir) await rm(workDir, { recursive: true, force: true });
});

// Smallest font per diagram in CSS pixels. Depending on the diagram type, labels are SVG text or HTML.
const smallestFonts = (page) => page.locator('figure.diagram > svg').evaluateAll((svgs) => svgs.map((svg) => {
  const sizes = [...svg.querySelectorAll('*')]
    .filter((e) => !e.closest('style, title, desc, defs, marker, symbol, .sequenceNumber'))
    .filter((e) => [...e.childNodes].some((n) => n.nodeType === 3 && n.textContent.trim()))
    .map((e) => parseFloat(getComputedStyle(e).fontSize) * (e.closest('foreignObject') ?? e).getScreenCTM().a);
  return sizes.length ? Math.min(...sizes) : 0;
}));

const assertNoSidewaysScroll = async (file) => {
  for (const width of NARROW) {
    const page = await browser.newPage({ viewport: { width, height: 800 } });
    await page.goto(pathToFileURL(file).href);
    const { content, visible } = await page.evaluate(() => ({
      content: document.scrollingElement.scrollWidth, visible: document.scrollingElement.clientWidth,
    }));
    assert.ok(content <= visible, `${path.basename(file)} at ${width} px: ${content} > ${visible}`);
    for (const px of await smallestFonts(page)) {
      assert.ok(px >= MIN_SCREEN_FONT_PX - 0.01, `${path.basename(file)} at ${width} px: font ${px.toFixed(1)} px`);
    }
    await page.close();
  }
};

const openPrint = async (target) => {
  const page = await browser.newPage({ viewport: { width: A4_CONTENT_PX, height: A4_CONTENT_HEIGHT_PX } });
  await page.emulateMedia({ media: 'print' });
  await page.goto(pathToFileURL(path.join(target, 'print.html')).href);
  return page;
};

const assertPrintDimensions = async (target) => {
  const page = await openPrint(target);
  const findings = await page.evaluate(([width, height]) => {
    const name = (e) => `${e.tagName.toLowerCase()} „${e.textContent.trim().slice(0, 30)}“`;
    const tooWide = [...document.querySelectorAll('table, pre, figure, figure > svg, img')]
      .filter((e) => e.getBoundingClientRect().left < -0.5 || e.getBoundingClientRect().right > width + 0.5)
      .map((e) => `too wide: ${name(e)}`);
    const clipped = [...document.querySelectorAll('body, body *')]
      .filter((e) => e instanceof HTMLElement && !e.closest('svg') && e.clientWidth && e.scrollWidth > e.clientWidth)
      .map((e) => `clipped: ${name(e)}`);
    const tooTall = [...document.querySelectorAll('figure.diagram')]
      .filter((e) => e.getBoundingClientRect().height > height)
      .map((e) => `too tall: ${name(e)}`);
    // Half of the outer table border sticks out of the table and needs room at the edge.
    const borders = [...document.querySelectorAll('table')]
      .filter((e) => e.getBoundingClientRect().left < 0.5 || e.getBoundingClientRect().right > width - 0.5)
      .map((e) => `border cut off: ${name(e)}`);
    return [...tooWide, ...clipped, ...tooTall, ...borders];
  }, [A4_CONTENT_PX, A4_CONTENT_HEIGHT_PX]);
  assert.deepEqual(findings, []);
  await page.close();
};

const pageCount = async (target) => (await readFile(path.join(target, 'presentation.pdf'))).toString('latin1').match(/\/Type\s*\/Page\b/g).length;

describe('Walking skeleton export', () => {
  let target;
  let html;

  before(async () => {
    target = path.join(workDir, 'walking-skeleton');
    await exportPresentation({ source: testSource('walking-skeleton'), target, browser, keepPrintDocument: true });
    html = await readFile(path.join(target, 'login.html'), 'utf8');
  });

  it('REQ-021: turns a chapter into a German HTML page with a title', () => {
    assert.match(html, /<html lang="de">/);
    assert.match(html, /<title>Login über ein Backend for Frontend<\/title>/);
    assert.match(html, /<table>/);
  });

  it('REQ-021: shows the diagram as a graphic instead of source code', async () => {
    assert.doesNotMatch(html, /sequenceDiagram|language-mermaid/);
    const page = await browser.newPage();
    await page.goto(pathToFileURL(path.join(target, 'login.html')).href);
    const graphic = page.locator('figure.diagram svg');
    assert.equal(await graphic.count(), 1);
    const { width, height } = await graphic.boundingBox();
    assert.ok(width > 400 && height > 400, `graphic too small: ${width}x${height}`);
    // Wrapped text is spread over several elements, so compare without whitespace.
    assert.match((await graphic.textContent()).replace(/\s/g, ''), /TokensbleibenimBFF/);
    await page.close();
  });

  it('REQ-021: delivers a page without JavaScript', () => {
    assert.doesNotMatch(html, /<script/i);
  });

  it('REQ-022: produces an A4 PDF', async () => {
    const pdf = await readFile(path.join(target, 'presentation.pdf'));
    assert.equal(pdf.subarray(0, 5).toString(), '%PDF-');
    const [, width, height] = pdf.toString('latin1').match(/\/MediaBox\s*\[0 0 ([\d.]+) ([\d.]+)\]/);
    assert.equal(Math.round(width), A4_POINTS.width);
    assert.equal(Math.round(height), A4_POINTS.height);
  });

  it('REQ-022: shows diagram text in the PDF at a readable font size', async () => {
    const page = await browser.newPage({ viewport: { width: A4_CONTENT_PX, height: 1000 } });
    await page.emulateMedia({ media: 'print' });
    await page.goto(pathToFileURL(path.join(target, 'print.html')).href);
    const smallestPx = await page.locator('figure.diagram svg').evaluate((svg) => {
      const scale = svg.getScreenCTM().a;
      // The step numbers in the circles are deliberately smaller and carry no meaning.
      const labels = [...svg.querySelectorAll('text:not(.sequenceNumber)')].filter((t) => t.textContent.trim());
      return Math.min(...labels.map((t) => parseFloat(getComputedStyle(t.querySelector('tspan') ?? t).fontSize) * scale));
    });
    await page.close();
    const points = smallestPx * 0.75;
    assert.ok(points >= MIN_FONT_PT, `smallest font: ${points.toFixed(1)} pt`);
  });

  it('NFR-005: does not scroll sideways at 320 and 640 px and keeps diagrams readable', () => assertNoSidewaysScroll(path.join(target, 'login.html')));

  it('REQ-022: clips neither table nor code nor diagram in print', () => assertPrintDimensions(target));
});

describe('Browser verification', () => {
  it('NFR-002: rejects a browser with a different checksum', async () => {
    const folder = await mkdtemp(path.join(tmpdir(), 'browser-'));
    const file = path.join(folder, 'browser');
    await writeFile(file, 'tampered');
    await assert.rejects(verifyBrowser(file, 'linux-x64'), /Prüfsumme/);
    await rm(folder, { recursive: true });
  });

  it('NFR-002: rejects a platform without a stored checksum', async () => {
    await assert.rejects(verifyBrowser('any', 'unknown-x64'), /keine Prüfsumme.*unknown-x64/);
  });
});

describe('Multi-chapter export', () => {
  const PAGES = ['index.html', '02-basics.html', '01-flow.html'];
  let target;
  const read = (file) => readFile(path.join(target, file), 'utf8');
  const openPage = async (file) => {
    const page = await browser.newPage();
    await page.goto(pathToFileURL(path.join(target, file)).href);
    return page;
  };

  before(async () => {
    target = path.join(workDir, 'multi-chapter');
    await exportPresentation({ source: testSource('multi-chapter'), target, browser, keepPrintDocument: true });
  });

  it('REQ-021: links all chapters on every page in the order of the overview', async () => {
    for (const file of PAGES) {
      const page = await openPage(file);
      const links = page.getByRole('navigation', { name: 'Kapitel' }).getByRole('link');
      assert.deepEqual(await links.evaluateAll((l) => l.map((a) => a.getAttribute('href'))), PAGES);
      const current = page.locator('nav [aria-current="page"]');
      assert.equal(await current.getAttribute('href'), file);
      await page.close();
    }
  });

  it('REQ-021: offers paging to the previous and next chapter', async () => {
    const [start, middle, end] = await Promise.all(PAGES.map(read));
    assert.doesNotMatch(start, /rel="prev"/);
    assert.match(start, /rel="next" href="02-basics.html"/);
    assert.match(middle, /rel="prev" href="index.html"/);
    assert.match(middle, /rel="next" href="01-flow.html"/);
    assert.doesNotMatch(end, /rel="next"/);
  });

  it('REQ-021: shows all diagrams as graphics and no JavaScript in every chapter', async () => {
    for (const [file, count] of [['02-basics.html', 1], ['01-flow.html', 2]]) {
      const page = await openPage(file);
      assert.equal(await page.locator('figure.diagram > svg').count(), count);
      assert.doesNotMatch(await read(file), /<script|language-mermaid|<!--/i);
      await page.close();
    }
  });

  it('REQ-024: rewrites internal links to HTML pages and GitHub-compatible anchors', async () => {
    const basics = await read('02-basics.html');
    assert.match(basics, /<h2 id="über-cookies--sitzungen">/);
    assert.match(basics, /href="01-flow.html"/);
    assert.match(basics, /href="01-flow.html#beispiel-1"/);
    assert.match(basics, /href="#grundlagen"/);
    assert.match(basics, /href="mailto:team@example.org"/);
    assert.match(await read('01-flow.html'), /<h2 id="beispiel-1">/);
    assert.match(await read('index.html'), /href="https:\/\/example.org\/quelle"/);
  });

  it('NFR-003: renders every page with style and image without external requests', async () => {
    const page = await browser.newPage();
    const requests = [];
    const violations = [];
    page.on('request', (r) => requests.push(r.url()));
    page.on('console', (m) => m.type() === 'error' && violations.push(m.text()));
    await page.goto(pathToFileURL(path.join(target, 'index.html')).href);
    for (const file of [...PAGES, PAGES[0]]) {
      await page.locator(`nav[aria-label="Kapitel"] a[href="${file}"]`).click();
      await page.waitForURL(pathToFileURL(path.join(target, file)).href);
      // The width is only limited when the stylesheet is loaded.
      assert.equal(await page.locator('main').evaluate((m) => getComputedStyle(m).maxWidth !== 'none'), true, file);
      for (const width of await page.locator('img').evaluateAll((b) => b.map((i) => i.naturalWidth))) {
        assert.ok(width > 0, `image missing on ${file}`);
      }
    }
    assert.ok(requests.length >= PAGES.length);
    assert.deepEqual(requests.filter((u) => !/^(file|data):/.test(u)), []);
    assert.deepEqual(violations, []);
    await page.close();
  });

  it('NFR-003: forbids external sources via Content Security Policy', async () => {
    for (const file of [...PAGES, 'print.html']) {
      assert.match(await read(file), /http-equiv="Content-Security-Policy" content="default-src 'none'; img-src/);
    }
  });

  it('REQ-022: orders table of contents and chapters in the print document like the overview', async () => {
    const page = await openPage('print.html');
    const contents = page.locator('.title-page nav a');
    assert.deepEqual(await contents.allTextContents(), ['Testpräsentation', 'Grundlagen', 'Ablauf']);
    assert.deepEqual(await contents.evaluateAll((l) => l.map((a) => a.getAttribute('href'))), ['#c0', '#c1', '#c2']);
    assert.deepEqual(await page.locator('section.chapter').evaluateAll((l) => l.map((s) => s.id)), ['c0', 'c1', 'c2']);
    await page.close();
  });

  it('REQ-022: keeps all IDs unique and all jump targets present in the print document', async () => {
    const page = await openPage('print.html');
    const { duplicated, dangling } = await page.evaluate(() => {
      const ids = [...document.querySelectorAll('[id]')].map((e) => e.id);
      const targets = [...document.querySelectorAll('a[href^="#"]')].map((a) => decodeURIComponent(a.getAttribute('href').slice(1)));
      return { duplicated: ids.filter((id, i) => ids.indexOf(id) !== i), dangling: targets.filter((t) => !ids.includes(t)) };
    });
    assert.deepEqual(duplicated, []);
    assert.deepEqual(dangling, []);
    await page.close();
  });

  it('NFR-005: passes the WCAG 2.2 AA check on every page', async () => {
    // Only this context bypasses the CSP so axe can be injected; the output stays unchanged.
    const context = await browser.newContext({ bypassCSP: true });
    const findings = [];
    for (const file of [...PAGES, 'print.html']) {
      // Narrow only where content scrolls sideways; an axe run costs seconds on weak machines.
      for (const width of file === '02-basics.html' ? [1280, 320] : [1280]) {
        const page = await context.newPage();
        await page.setViewportSize({ width, height: 800 });
        await page.goto(pathToFileURL(path.join(target, file)).href);
        await page.addScriptTag({ path: AXE });
        const violations = await page.evaluate(async (values) => (await globalThis.axe.run(document, { runOnly: { type: 'tag', values } }))
          .violations.flatMap((v) => v.nodes.map((n) => `${v.id}: ${n.target.join(' ')}`)), WCAG);
        findings.push(...violations.map((v) => `${file} (${width} px) ${v}`));
        await page.close();
      }
    }
    await context.close();
    assert.deepEqual(findings, []);
  });

  it('NFR-005: exposes every diagram as an image with name and description', async () => {
    const page = await openPage('02-basics.html');
    const image = page.getByRole('img', { name: 'Weg' });
    assert.equal(await image.count(), 1);
    const description = await image.evaluate((svg) => document.getElementById(svg.getAttribute('aria-describedby'))?.textContent);
    assert.match(description, /Browser über das BFF\s+und den Identity Server/);
    await page.close();
  });

  it('NFR-005: makes every diagram keyboard reachable and names it', async () => {
    const page = await openPage('01-flow.html');
    for (const name of ['Diagramm: Aufruf', 'Diagramm: Antwort']) {
      const figure = page.getByRole('figure', { name });
      assert.equal(await figure.getAttribute('tabindex'), '0', name);
    }
    await page.close();
  });

  it('NFR-005: starts the tab order with a skip link and shows the focus', async () => {
    const page = await openPage('02-basics.html');
    const expected = await page.locator('a[href], [tabindex="0"]').count();
    const focused = () => page.evaluate(() => {
      const e = document.activeElement;
      const style = getComputedStyle(e);
      const box = e.getBoundingClientRect();
      return {
        text: e.textContent.trim(),
        index: [...document.querySelectorAll('a[href], [tabindex="0"]')].indexOf(e),
        visible: style.outlineStyle === 'solid' && parseFloat(style.outlineWidth) >= 2 && box.right > 0 && box.bottom > 0,
        inContent: Boolean(e.closest('main')),
      };
    });
    for (let i = 0; i < expected; i++) {
      await page.keyboard.press('Tab');
      const { text, index, visible } = await focused();
      if (i === 0) assert.equal(text, 'Zum Inhalt springen');
      assert.equal(index, i, `order at „${text}“`);
      assert.ok(visible, `focus not visible: „${text}“`);
    }
    await page.reload();
    await page.keyboard.press('Tab');
    await page.keyboard.press('Enter');
    await page.keyboard.press('Tab');
    assert.equal((await focused()).inContent, true);
    await page.close();
  });

  it('NFR-005: does not scroll sideways at 320 and 640 px and keeps diagrams readable', async () => {
    for (const file of PAGES) await assertNoSidewaysScroll(path.join(target, file));
  });

  it('REQ-022: clips neither table nor code nor diagram in print', () => assertPrintDimensions(target));

  it('REQ-022: splits neither short words nor dates in tables when printing', async () => {
    const page = await openPrint(target);
    const split = await page.locator('th, td').evaluateAll((cells) => cells.flatMap((cell) => {
      const findings = [];
      const texts = document.createTreeWalker(cell, NodeFilter.SHOW_TEXT);
      while (texts.nextNode()) {
        // Long words may be hyphenated, dates and short words may not.
        for (const word of texts.currentNode.data.matchAll(/\d{4}-\d{2}-\d{2}|(?<![\p{L}-])\p{L}{2,9}(?![\p{L}-])/gu)) {
          const range = document.createRange();
          range.setStart(texts.currentNode, word.index);
          range.setEnd(texts.currentNode, word.index + word[0].length);
          if (new Set([...range.getClientRects()].map((r) => Math.round(r.top))).size > 1) findings.push(word[0]);
        }
      }
      return findings;
    }));
    await page.close();
    assert.deepEqual(split, []);
  });

  it('REQ-021: shows character codes in titles as characters and derives matching anchors', async () => {
    const basics = await read('02-basics.html');
    assert.match(basics, /<h2 id="tabellenlesen--kurz--gut">/);
  });

  it('REQ-022: shows all diagrams in print at 8 pt or more', async () => {
    const page = await openPrint(target);
    const fonts = await smallestFonts(page);
    assert.equal(fonts.length, 3);
    for (const px of fonts) assert.ok(px * 0.75 >= MIN_FONT_PT, `smallest font: ${(px * 0.75).toFixed(1)} pt`);
    await page.close();
  });

  it('REQ-022: repeats neither the title nor the chapter list of the overview in print', async () => {
    const page = await openPage('print.html');
    assert.equal(await page.getByRole('heading', { name: 'Testpräsentation' }).count(), 1);
    assert.equal(await page.getByRole('heading', { name: 'Kapitel', exact: true }).count(), 0);
    const overview = page.locator('section#c0');
    assert.equal(await overview.locator('ol, ul').count(), 0);
    assert.match(await overview.textContent(), /Einleitung vor der Liste[\s\S]*Siehe auch Cookies/);
    // The jump targets of the omitted headings are on the title page.
    assert.equal(await page.locator('.title-page [id="c0-testpräsentation"]').count(), 1);
    assert.equal(await page.locator('.title-page [id="c0-kapitel"]').count(), 1);
    await page.close();
    // The single page stays complete.
    assert.match(await read('index.html'), /<h1 id="testpräsentation">[\s\S]*<h2 id="kapitel">[\s\S]*<ol>/);
  });
});

describe('Abort on faulty sources', () => {
  const assertFails = async (name, patterns) => {
    const target = path.join(workDir, `error-${name}`);
    await assert.rejects(exportPresentation({ source: testSource(`errors/${name}`), target, browser }), (error) => {
      for (const m of patterns) assert.match(error.message, m);
      return true;
    });
    assert.deepEqual((await readdir(workDir)).filter((d) => d.startsWith(`error-${name}`)), []);
  };

  it('REQ-022: aborts without an overview page', () => assertFails('no-readme', [/^README\.md: fehlt/m]));
  it('REQ-022: aborts without a chapter list', () => assertFails('no-list', [/^README\.md: .*Liste/m]));
  it('REQ-022: aborts on an empty chapter list', () => assertFails('empty-list', [/^README\.md: .*Liste/m]));
  it('REQ-022: reports missing, duplicate and unlisted chapters together', () => assertFails('chapter-list', [
    /^fehlt\.md: .*fehlt/m, /^README\.md: .*doppelt.*a\.md/m, /^README\.md: .*Diagramm.*Kapitelliste/m, /^forgotten\.md: .*nicht.*Kapitelliste/m,
  ]));
  it('REQ-024: names file and link for every link without a valid target', () => assertFails('links', [
    'gibt-es-nicht.md', 'README.md#nirgends', '#auch-nirgends', '../geheim.md', 'note.txt', 'javascript:alert',
  ].map((link) => new RegExp(`^a\\.md: .*${link.replace(/[.()]/g, '\\$&')}`, 'm')).concat(/^a\.md: Link ohne gültiges Ziel: $/m)));
  it('REQ-024: names file and path for missing, remote and outside images', () => assertFails('images', [
    /^a\.md: .*bilder\/fehlt\.png/m, /^a\.md: .*https:\/\/example\.org\/bild\.png/m, /^a\.md: .*\.\.\/\.\.\/multi-chapter/m,
  ]));
  it('NFR-003: aborts on raw HTML', () => assertFails('raw-html', [/^a\.md: .*<script>/m, /^a\.md: .*<b>/m]));
  it('REQ-021: aborts on unknown character codes in headings', () => assertFails('raw-html', [/^a\.md: .*&unbekannt;/m]));
  it('REQ-023: names file, number and message for a faulty diagram', () => assertFails('diagram', [
    /^broken\.md: Diagramm 2: .*(Parse|Syntax) error/im,
    // REQ-024: links in diagrams would be neither checked nor rewritten.
    /^broken\.md: Diagramm 3: .*Link.*gibt-es-nicht\.md/m,
  ]));

  it('NFR-005: names file and number of every diagram without accTitle or accDescr', () => assertFails('missing-description', [
    /^a\.md: Diagramm 2: .*accTitle/m, /^a\.md: Diagramm 3: .*accDescr/m, /^(?![\s\S]*Diagramm 1:)/,
  ]));
  it('REQ-022: aborts if a diagram would drop below 8 pt on A4', () => assertFails('small-font', [
    /^a\.md: Diagramm 2: .*\d+,\d pt/m, /^(?![\s\S]*Diagramm 1:)/,
  ]));
  it('REQ-023: exits with status 1 and a message without stack trace', () => {
    // Broken structure, so no second browser starts next to the shared one.
    const run = spawnSync(process.execPath, [SCRIPT, testSource('errors/links'), path.join(workDir, 'cli')], { encoding: 'utf8' });
    assert.equal(run.status, 1);
    assert.match(run.stderr, /^a\.md: .*gibt-es-nicht\.md/m);
    assert.doesNotMatch(run.stderr, /^\s+at /m);
  });
});

describe('Target folder protection', () => {
  const exportTo = (target, source = 'small') => exportPresentation({ source: testSource(source), target, browser });

  it('REQ-023: leaves the previous output unchanged on error', async () => {
    const target = path.join(workDir, 'existing');
    await exportTo(target);
    const previous = await readFile(path.join(target, 'one.html'), 'utf8');
    await assert.rejects(exportTo(target, 'errors/diagram'), /broken\.md/);
    assert.equal(await readFile(path.join(target, 'one.html'), 'utf8'), previous);
    assert.deepEqual((await readdir(workDir)).filter((d) => d.startsWith('existing')), ['existing']);
  });

  it('REQ-022: replaces an earlier output completely and without the intermediate document', async () => {
    const target = path.join(workDir, 'rerun');
    await mkdir(target);
    await exportTo(target);
    await writeFile(path.join(target, 'stale.html'), 'stale');
    await exportTo(target);
    assert.deepEqual((await readdir(target)).sort(), ['.presentation-export', 'index.html', 'one.html', 'presentation.pdf', 'style.css']);
  });

  it('REQ-022: leaves no blank page if the overview only has title and chapter list', async () => {
    const target = path.join(workDir, 'no-blank-page');
    await exportTo(target);
    // Title page and one chapter.
    assert.equal(await pageCount(target), 2);
  });

  it('REQ-023: does not replace a folder with foreign content', async () => {
    const target = path.join(workDir, 'foreign');
    await mkdir(target);
    await writeFile(path.join(target, 'important.txt'), 'keep');
    await assert.rejects(exportTo(target), /fremd/);
    assert.deepEqual(await readdir(target), ['important.txt']);
  });
});
