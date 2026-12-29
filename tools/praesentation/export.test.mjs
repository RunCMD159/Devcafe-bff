import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdir, mkdtemp, readdir, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { after, before, describe, it } from 'node:test';
import { pathToFileURL } from 'node:url';
import { exportiere, pruefeBrowser, starteBrowser } from './export.mjs';

const testquelle = (name) => path.join(import.meta.dirname, 'testquellen', name);
const SKRIPT = path.join(import.meta.dirname, 'export.mjs');
const A4_PUNKTE = { breite: 595, hoehe: 842 };
const A4_INHALT_PX = Math.round(((210 - 2 * 15) / 25.4) * 96);
const MIN_SCHRIFT_PT = 8;
const A4_INHALT_HOEHE_PX = Math.floor(((297 - 2 * 15) / 25.4) * 96);
const MIN_SCHRIFT_BILDSCHIRM_PX = 12;
const AXE = path.join(import.meta.dirname, 'node_modules/axe-core/axe.min.js');
const WCAG = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'];
// 640 px entspricht 1280 px bei 200 % Zoom.
const SCHMAL = [320, 640];

// Ein Browser für die ganze Datei: Jeder Start kostet auf schwachen Rechnern Sekunden.
let browser;
let browserStart;
let arbeit;

before(async () => {
  arbeit = await mkdtemp(path.join(tmpdir(), 'praesentation-test-'));
  browserStart = starteBrowser();
  browser = await browserStart;
});

after(async () => {
  // Sind alle Tests herausgefiltert, läuft dies schon vor dem Ende des Starts; sonst bliebe der Browser offen.
  await (await browserStart?.catch(() => null))?.close();
  if (arbeit) await rm(arbeit, { recursive: true, force: true });
});

// Kleinste Schrift je Diagramm in CSS-Pixeln. Beschriftungen stehen je nach Diagrammart in SVG-Text oder in HTML.
const kleinsteSchriften = (seite) => seite.locator('figure.diagramm > svg').evaluateAll((svgs) => svgs.map((svg) => {
  const groessen = [...svg.querySelectorAll('*')]
    .filter((e) => !e.closest('style, title, desc, defs, marker, symbol, .sequenceNumber'))
    .filter((e) => [...e.childNodes].some((k) => k.nodeType === 3 && k.textContent.trim()))
    .map((e) => parseFloat(getComputedStyle(e).fontSize) * (e.closest('foreignObject') ?? e).getScreenCTM().a);
  return groessen.length ? Math.min(...groessen) : 0;
}));

const ohneQuerrollen = async (datei) => {
  for (const breite of SCHMAL) {
    const seite = await browser.newPage({ viewport: { width: breite, height: 800 } });
    await seite.goto(pathToFileURL(datei).href);
    const { inhalt, sichtbar } = await seite.evaluate(() => ({
      inhalt: document.scrollingElement.scrollWidth, sichtbar: document.scrollingElement.clientWidth,
    }));
    assert.ok(inhalt <= sichtbar, `${path.basename(datei)} bei ${breite} px: ${inhalt} > ${sichtbar}`);
    for (const px of await kleinsteSchriften(seite)) {
      assert.ok(px >= MIN_SCHRIFT_BILDSCHIRM_PX - 0.01, `${path.basename(datei)} bei ${breite} px: Schrift ${px.toFixed(1)} px`);
    }
    await seite.close();
  }
};

const oeffneDruck = async (ziel) => {
  const seite = await browser.newPage({ viewport: { width: A4_INHALT_PX, height: A4_INHALT_HOEHE_PX } });
  await seite.emulateMedia({ media: 'print' });
  await seite.goto(pathToFileURL(path.join(ziel, 'druck.html')).href);
  return seite;
};

const pruefeDruckMasse = async (ziel) => {
  const seite = await oeffneDruck(ziel);
  const funde = await seite.evaluate(([breite, hoehe]) => {
    const name = (e) => `${e.tagName.toLowerCase()} „${e.textContent.trim().slice(0, 30)}“`;
    const zuBreit = [...document.querySelectorAll('table, pre, figure, figure > svg, img')]
      .filter((e) => e.getBoundingClientRect().left < -0.5 || e.getBoundingClientRect().right > breite + 0.5)
      .map((e) => `zu breit: ${name(e)}`);
    const beschnitten = [...document.querySelectorAll('body, body *')]
      .filter((e) => e instanceof HTMLElement && !e.closest('svg') && e.clientWidth && e.scrollWidth > e.clientWidth)
      .map((e) => `beschnitten: ${name(e)}`);
    const zuHoch = [...document.querySelectorAll('figure.diagramm')]
      .filter((e) => e.getBoundingClientRect().height > hoehe)
      .map((e) => `zu hoch: ${name(e)}`);
    // Der äußere Tabellenrahmen ragt zur Hälfte über die Tabelle hinaus und braucht am Rand Platz.
    const rahmen = [...document.querySelectorAll('table')]
      .filter((e) => e.getBoundingClientRect().left < 0.5 || e.getBoundingClientRect().right > breite - 0.5)
      .map((e) => `Rahmen abgeschnitten: ${name(e)}`);
    return [...zuBreit, ...beschnitten, ...zuHoch, ...rahmen];
  }, [A4_INHALT_PX, A4_INHALT_HOEHE_PX]);
  assert.deepEqual(funde, []);
  await seite.close();
};

const seitenzahl = async (ziel) => (await readFile(path.join(ziel, 'praesentation.pdf'))).toString('latin1').match(/\/Type\s*\/Page\b/g).length;

describe('Export des Durchstichs', () => {
  let ziel;
  let html;

  before(async () => {
    ziel = path.join(arbeit, 'durchstich');
    await exportiere({ quelle: testquelle('durchstich'), ziel, browser, druckBehalten: true });
    html = await readFile(path.join(ziel, 'login.html'), 'utf8');
  });

  it('REQ-021: wandelt ein Kapitel in eine deutsche HTML-Seite mit Titel um', () => {
    assert.match(html, /<html lang="de">/);
    assert.match(html, /<title>Login über ein Backend for Frontend<\/title>/);
    assert.match(html, /<table>/);
  });

  it('REQ-021: zeigt das Diagramm als Grafik statt als Quelltext', async () => {
    assert.doesNotMatch(html, /sequenceDiagram|language-mermaid/);
    const seite = await browser.newPage();
    await seite.goto(pathToFileURL(path.join(ziel, 'login.html')).href);
    const grafik = seite.locator('figure.diagramm svg');
    assert.equal(await grafik.count(), 1);
    const { width, height } = await grafik.boundingBox();
    assert.ok(width > 400 && height > 400, `Grafik zu klein: ${width}x${height}`);
    // Umbrochene Texte stehen in mehreren Elementen, daher ohne Leerraum vergleichen.
    assert.match((await grafik.textContent()).replace(/\s/g, ''), /TokensbleibenimBFF/);
    await seite.close();
  });

  it('REQ-021: liefert eine Seite ohne JavaScript aus', () => {
    assert.doesNotMatch(html, /<script/i);
  });

  it('REQ-022: erzeugt ein PDF im Format A4', async () => {
    const pdf = await readFile(path.join(ziel, 'praesentation.pdf'));
    assert.equal(pdf.subarray(0, 5).toString(), '%PDF-');
    const [, breite, hoehe] = pdf.toString('latin1').match(/\/MediaBox\s*\[0 0 ([\d.]+) ([\d.]+)\]/);
    assert.equal(Math.round(breite), A4_PUNKTE.breite);
    assert.equal(Math.round(hoehe), A4_PUNKTE.hoehe);
  });

  it('REQ-022: zeigt Diagrammtexte im PDF mit lesbarer Schriftgröße', async () => {
    const seite = await browser.newPage({ viewport: { width: A4_INHALT_PX, height: 1000 } });
    await seite.emulateMedia({ media: 'print' });
    await seite.goto(pathToFileURL(path.join(ziel, 'druck.html')).href);
    const kleinsteInPx = await seite.locator('figure.diagramm svg').evaluate((svg) => {
      const massstab = svg.getScreenCTM().a;
      // Die Schrittnummern in den Kreisen sind bewusst kleiner und nicht sinntragend.
      const texte = [...svg.querySelectorAll('text:not(.sequenceNumber)')].filter((t) => t.textContent.trim());
      return Math.min(...texte.map((t) => parseFloat(getComputedStyle(t.querySelector('tspan') ?? t).fontSize) * massstab));
    });
    await seite.close();
    const punkte = kleinsteInPx * 0.75;
    assert.ok(punkte >= MIN_SCHRIFT_PT, `Kleinste Schrift: ${punkte.toFixed(1)} pt`);
  });

  it('NFR-005: rollt bei 320 und 640 px nicht quer und hält Diagramme lesbar', () => ohneQuerrollen(path.join(ziel, 'login.html')));

  it('REQ-022: schneidet im Druck weder Tabelle noch Code noch Diagramm ab', () => pruefeDruckMasse(ziel));
});

describe('Prüfung des Browsers', () => {
  it('NFR-002: lehnt einen Browser mit abweichender Prüfsumme ab', async () => {
    const ordner = await mkdtemp(path.join(tmpdir(), 'browser-'));
    const datei = path.join(ordner, 'browser');
    await writeFile(datei, 'manipuliert');
    await assert.rejects(pruefeBrowser(datei, 'linux-x64'), /Prüfsumme/);
    await rm(ordner, { recursive: true });
  });

  it('NFR-002: lehnt eine Plattform ohne hinterlegte Prüfsumme ab', async () => {
    await assert.rejects(pruefeBrowser('egal', 'unbekannt-x64'), /keine Prüfsumme.*unbekannt-x64/);
  });
});

describe('Export mehrerer Kapitel', () => {
  const SEITEN = ['index.html', '02-grundlagen.html', '01-ablauf.html'];
  let ziel;
  const lies = (datei) => readFile(path.join(ziel, datei), 'utf8');
  const oeffne = async (datei) => {
    const seite = await browser.newPage();
    await seite.goto(pathToFileURL(path.join(ziel, datei)).href);
    return seite;
  };

  before(async () => {
    ziel = path.join(arbeit, 'mehrkapitel');
    await exportiere({ quelle: testquelle('mehrkapitel'), ziel, browser, druckBehalten: true });
  });

  it('REQ-021: verlinkt auf jeder Seite alle Kapitel in der Reihenfolge der Übersicht', async () => {
    for (const datei of SEITEN) {
      const seite = await oeffne(datei);
      const links = seite.getByRole('navigation', { name: 'Kapitel' }).getByRole('link');
      assert.deepEqual(await links.evaluateAll((l) => l.map((a) => a.getAttribute('href'))), SEITEN);
      const aktuell = seite.locator('nav [aria-current="page"]');
      assert.equal(await aktuell.getAttribute('href'), datei);
      await seite.close();
    }
  });

  it('REQ-021: bietet Blättern zum vorigen und nächsten Kapitel', async () => {
    const [start, mitte, ende] = await Promise.all(SEITEN.map(lies));
    assert.doesNotMatch(start, /rel="prev"/);
    assert.match(start, /rel="next" href="02-grundlagen.html"/);
    assert.match(mitte, /rel="prev" href="index.html"/);
    assert.match(mitte, /rel="next" href="01-ablauf.html"/);
    assert.doesNotMatch(ende, /rel="next"/);
  });

  it('REQ-021: zeigt in jedem Kapitel alle Diagramme als Grafik und kein JavaScript', async () => {
    for (const [datei, anzahl] of [['02-grundlagen.html', 1], ['01-ablauf.html', 2]]) {
      const seite = await oeffne(datei);
      assert.equal(await seite.locator('figure.diagramm > svg').count(), anzahl);
      assert.doesNotMatch(await lies(datei), /<script|language-mermaid|<!--/i);
      await seite.close();
    }
  });

  it('REQ-024: schreibt interne Links auf HTML-Seiten und GitHub-kompatible Anker um', async () => {
    const grundlagen = await lies('02-grundlagen.html');
    assert.match(grundlagen, /<h2 id="über-cookies--sitzungen">/);
    assert.match(grundlagen, /href="01-ablauf.html"/);
    assert.match(grundlagen, /href="01-ablauf.html#beispiel-1"/);
    assert.match(grundlagen, /href="#grundlagen"/);
    assert.match(grundlagen, /href="mailto:team@example.org"/);
    assert.match(await lies('01-ablauf.html'), /<h2 id="beispiel-1">/);
    assert.match(await lies('index.html'), /href="https:\/\/example.org\/quelle"/);
  });

  it('NFR-003: stellt jede Seite samt Stil und Bild ohne externe Anfrage dar', async () => {
    const seite = await browser.newPage();
    const anfragen = [];
    const verstoesse = [];
    seite.on('request', (a) => anfragen.push(a.url()));
    seite.on('console', (m) => m.type() === 'error' && verstoesse.push(m.text()));
    await seite.goto(pathToFileURL(path.join(ziel, 'index.html')).href);
    for (const datei of [...SEITEN, SEITEN[0]]) {
      await seite.locator(`nav[aria-label="Kapitel"] a[href="${datei}"]`).click();
      await seite.waitForURL(pathToFileURL(path.join(ziel, datei)).href);
      // Nur mit geladenem Stylesheet ist die Breite begrenzt.
      assert.equal(await seite.locator('main').evaluate((m) => getComputedStyle(m).maxWidth !== 'none'), true, datei);
      for (const breite of await seite.locator('img').evaluateAll((b) => b.map((i) => i.naturalWidth))) {
        assert.ok(breite > 0, `Bild fehlt auf ${datei}`);
      }
    }
    assert.ok(anfragen.length >= SEITEN.length);
    assert.deepEqual(anfragen.filter((u) => !/^(file|data):/.test(u)), []);
    assert.deepEqual(verstoesse, []);
    await seite.close();
  });

  it('NFR-003: verbietet fremde Quellen per Content Security Policy', async () => {
    for (const datei of [...SEITEN, 'druck.html']) {
      assert.match(await lies(datei), /http-equiv="Content-Security-Policy" content="default-src 'none'; img-src/);
    }
  });

  it('REQ-022: ordnet im Druckdokument Inhaltsverzeichnis und Kapitel wie die Übersicht', async () => {
    const seite = await oeffne('druck.html');
    const verzeichnis = seite.locator('.titelseite nav a');
    assert.deepEqual(await verzeichnis.allTextContents(), ['Testpräsentation', 'Grundlagen', 'Ablauf']);
    assert.deepEqual(await verzeichnis.evaluateAll((l) => l.map((a) => a.getAttribute('href'))), ['#k0', '#k1', '#k2']);
    assert.deepEqual(await seite.locator('section.kapitel').evaluateAll((l) => l.map((s) => s.id)), ['k0', 'k1', 'k2']);
    await seite.close();
  });

  it('REQ-022: hält im Druckdokument alle IDs eindeutig und alle Sprungziele vorhanden', async () => {
    const seite = await oeffne('druck.html');
    const { doppelt, offen } = await seite.evaluate(() => {
      const ids = [...document.querySelectorAll('[id]')].map((e) => e.id);
      const ziele = [...document.querySelectorAll('a[href^="#"]')].map((a) => decodeURIComponent(a.getAttribute('href').slice(1)));
      return { doppelt: ids.filter((id, i) => ids.indexOf(id) !== i), offen: ziele.filter((z) => !ids.includes(z)) };
    });
    assert.deepEqual(doppelt, []);
    assert.deepEqual(offen, []);
    await seite.close();
  });

  it('NFR-005: besteht auf jeder Seite die Prüfung nach WCAG 2.2 AA', async () => {
    // Nur dieser Kontext umgeht die CSP, damit axe eingefügt werden kann; die Ausgabe bleibt unverändert.
    const kontext = await browser.newContext({ bypassCSP: true });
    const funde = [];
    for (const datei of [...SEITEN, 'druck.html']) {
      // Schmal nur dort, wo Inhalte quer rollen; ein axe-Lauf kostet auf schwachen Rechnern Sekunden.
      for (const width of datei === '02-grundlagen.html' ? [1280, 320] : [1280]) {
        const seite = await kontext.newPage();
        await seite.setViewportSize({ width, height: 800 });
        await seite.goto(pathToFileURL(path.join(ziel, datei)).href);
        await seite.addScriptTag({ path: AXE });
        const verstoesse = await seite.evaluate(async (werte) => (await globalThis.axe.run(document, { runOnly: { type: 'tag', values: werte } }))
          .violations.flatMap((v) => v.nodes.map((n) => `${v.id}: ${n.target.join(' ')}`)), WCAG);
        funde.push(...verstoesse.map((v) => `${datei} (${width} px) ${v}`));
        await seite.close();
      }
    }
    await kontext.close();
    assert.deepEqual(funde, []);
  });

  it('NFR-005: gibt jedes Diagramm als Bild mit Name und Beschreibung aus', async () => {
    const seite = await oeffne('02-grundlagen.html');
    const bild = seite.getByRole('img', { name: 'Weg' });
    assert.equal(await bild.count(), 1);
    const beschreibung = await bild.evaluate((svg) => document.getElementById(svg.getAttribute('aria-describedby'))?.textContent);
    assert.match(beschreibung, /Browser über das BFF\s+und den Identity Server/);
    await seite.close();
  });

  it('NFR-005: macht jedes Diagramm per Tastatur erreichbar und benennt es', async () => {
    const seite = await oeffne('01-ablauf.html');
    for (const name of ['Diagramm: Aufruf', 'Diagramm: Antwort']) {
      const figur = seite.getByRole('figure', { name });
      assert.equal(await figur.getAttribute('tabindex'), '0', name);
    }
    await seite.close();
  });

  it('NFR-005: beginnt die Tab-Reihenfolge mit einem Sprunglink und zeigt den Fokus', async () => {
    const seite = await oeffne('02-grundlagen.html');
    const erwartet = await seite.locator('a[href], [tabindex="0"]').count();
    const aktiv = () => seite.evaluate(() => {
      const e = document.activeElement;
      const stil = getComputedStyle(e);
      const flaeche = e.getBoundingClientRect();
      return {
        text: e.textContent.trim(),
        nummer: [...document.querySelectorAll('a[href], [tabindex="0"]')].indexOf(e),
        sichtbar: stil.outlineStyle === 'solid' && parseFloat(stil.outlineWidth) >= 2 && flaeche.right > 0 && flaeche.bottom > 0,
        imInhalt: Boolean(e.closest('main')),
      };
    });
    for (let i = 0; i < erwartet; i++) {
      await seite.keyboard.press('Tab');
      const { text, nummer, sichtbar } = await aktiv();
      if (i === 0) assert.equal(text, 'Zum Inhalt springen');
      assert.equal(nummer, i, `Reihenfolge bei „${text}“`);
      assert.ok(sichtbar, `Fokus nicht sichtbar: „${text}“`);
    }
    await seite.reload();
    await seite.keyboard.press('Tab');
    await seite.keyboard.press('Enter');
    await seite.keyboard.press('Tab');
    assert.equal((await aktiv()).imInhalt, true);
    await seite.close();
  });

  it('NFR-005: rollt bei 320 und 640 px nicht quer und hält Diagramme lesbar', async () => {
    for (const datei of SEITEN) await ohneQuerrollen(path.join(ziel, datei));
  });

  it('REQ-022: schneidet im Druck weder Tabelle noch Code noch Diagramm ab', () => pruefeDruckMasse(ziel));

  it('REQ-022: trennt im Druck weder kurze Wörter noch Datumsangaben in Tabellen', async () => {
    const seite = await oeffneDruck(ziel);
    const getrennt = await seite.locator('th, td').evaluateAll((zellen) => zellen.flatMap((zelle) => {
      const funde = [];
      const texte = document.createTreeWalker(zelle, NodeFilter.SHOW_TEXT);
      while (texte.nextNode()) {
        // Lange Wörter dürfen eine Silbentrennung haben, Datumsangaben und kurze Wörter nicht.
        for (const wort of texte.currentNode.data.matchAll(/\d{4}-\d{2}-\d{2}|(?<![\p{L}-])\p{L}{2,9}(?![\p{L}-])/gu)) {
          const bereich = document.createRange();
          bereich.setStart(texte.currentNode, wort.index);
          bereich.setEnd(texte.currentNode, wort.index + wort[0].length);
          if (new Set([...bereich.getClientRects()].map((r) => Math.round(r.top))).size > 1) funde.push(wort[0]);
        }
      }
      return funde;
    }));
    await seite.close();
    assert.deepEqual(getrennt, []);
  });

  it('REQ-021: zeigt Zeichencodes in Titeln als Zeichen und bildet daraus passende Anker', async () => {
    const grundlagen = await lies('02-grundlagen.html');
    assert.match(grundlagen, /<h2 id="tabellenlesen--kurz--gut">/);
  });

  it('REQ-022: zeigt alle Diagramme im Druck mit mindestens 8 pt', async () => {
    const seite = await oeffneDruck(ziel);
    const schriften = await kleinsteSchriften(seite);
    assert.equal(schriften.length, 3);
    for (const px of schriften) assert.ok(px * 0.75 >= MIN_SCHRIFT_PT, `Kleinste Schrift: ${(px * 0.75).toFixed(1)} pt`);
    await seite.close();
  });

  it('REQ-022: wiederholt im Druck weder den Titel noch die Kapitelliste der Übersicht', async () => {
    const seite = await oeffne('druck.html');
    assert.equal(await seite.getByRole('heading', { name: 'Testpräsentation' }).count(), 1);
    assert.equal(await seite.getByRole('heading', { name: 'Kapitel', exact: true }).count(), 0);
    const uebersicht = seite.locator('section#k0');
    assert.equal(await uebersicht.locator('ol, ul').count(), 0);
    assert.match(await uebersicht.textContent(), /Einleitung vor der Liste[\s\S]*Siehe auch Cookies/);
    // Die Sprungziele der ausgelassenen Überschriften liegen auf der Titelseite.
    assert.equal(await seite.locator('.titelseite [id="k0-testpräsentation"]').count(), 1);
    assert.equal(await seite.locator('.titelseite [id="k0-kapitel"]').count(), 1);
    await seite.close();
    // Die Einzelseite bleibt vollständig.
    assert.match(await lies('index.html'), /<h1 id="testpräsentation">[\s\S]*<h2 id="kapitel">[\s\S]*<ol>/);
  });
});

describe('Abbruch bei fehlerhaften Quellen', () => {
  const scheitert = async (name, muster) => {
    const ziel = path.join(arbeit, `fehler-${name}`);
    await assert.rejects(exportiere({ quelle: testquelle(`fehler/${name}`), ziel, browser }), (fehler) => {
      for (const m of muster) assert.match(fehler.message, m);
      return true;
    });
    assert.deepEqual((await readdir(arbeit)).filter((d) => d.startsWith(`fehler-${name}`)), []);
  };

  it('REQ-022: bricht ohne Übersichtsseite ab', () => scheitert('ohne-readme', [/^README\.md: fehlt/m]));
  it('REQ-022: bricht ohne Kapitelliste ab', () => scheitert('ohne-liste', [/^README\.md: .*Liste/m]));
  it('REQ-022: bricht bei leerer Kapitelliste ab', () => scheitert('leere-liste', [/^README\.md: .*Liste/m]));
  it('REQ-022: meldet fehlende, doppelte und nicht gelistete Kapitel gemeinsam', () => scheitert('kapitelliste', [
    /^fehlt\.md: .*fehlt/m, /^README\.md: .*doppelt.*a\.md/m, /^README\.md: .*Diagramm.*Kapitelliste/m, /^vergessen\.md: .*nicht.*Kapitelliste/m,
  ]));
  it('REQ-024: nennt Datei und Link für jeden Link ohne gültiges Ziel', () => scheitert('links', [
    'gibt-es-nicht.md', 'README.md#nirgends', '#auch-nirgends', '../geheim.md', 'notiz.txt', 'javascript:alert',
  ].map((link) => new RegExp(`^a\\.md: .*${link.replace(/[.()]/g, '\\$&')}`, 'm')).concat(/^a\.md: Link ohne gültiges Ziel: $/m)));
  it('REQ-024: nennt Datei und Pfad für fehlende, ferne und außerhalb liegende Bilder', () => scheitert('bilder', [
    /^a\.md: .*bilder\/fehlt\.png/m, /^a\.md: .*https:\/\/example\.org\/bild\.png/m, /^a\.md: .*\.\.\/\.\.\/mehrkapitel/m,
  ]));
  it('NFR-003: bricht bei rohem HTML ab', () => scheitert('roh-html', [/^a\.md: .*<script>/m, /^a\.md: .*<b>/m]));
  it('REQ-021: bricht bei unbekannten Zeichencodes in Überschriften ab', () => scheitert('roh-html', [/^a\.md: .*&unbekannt;/m]));
  it('REQ-023: nennt Datei, Nummer und Meldung bei fehlerhaftem Diagramm', () => scheitert('diagramm', [
    /^kaputt\.md: Diagramm 2: .*(Parse|Syntax) error/im,
    // REQ-024: Links in Diagrammen würden weder geprüft noch umgeschrieben.
    /^kaputt\.md: Diagramm 3: .*Link.*gibt-es-nicht\.md/m,
  ]));

  it('NFR-005: nennt Datei und Nummer jedes Diagramms ohne accTitle oder accDescr', () => scheitert('beschreibung-fehlt', [
    /^a\.md: Diagramm 2: .*accTitle/m, /^a\.md: Diagramm 3: .*accDescr/m, /^(?![\s\S]*Diagramm 1:)/,
  ]));
  it('REQ-022: bricht ab, wenn ein Diagramm auf A4 unter 8 pt fiele', () => scheitert('kleine-schrift', [
    /^a\.md: Diagramm 2: .*\d+,\d pt/m, /^(?![\s\S]*Diagramm 1:)/,
  ]));
  it('REQ-023: beendet den Aufruf mit Status 1 und Meldung ohne Stacktrace', () => {
    // Fehlerhafte Struktur, damit neben dem gemeinsamen Browser kein zweiter startet.
    const lauf = spawnSync(process.execPath, [SKRIPT, testquelle('fehler/links'), path.join(arbeit, 'cli')], { encoding: 'utf8' });
    assert.equal(lauf.status, 1);
    assert.match(lauf.stderr, /^a\.md: .*gibt-es-nicht\.md/m);
    assert.doesNotMatch(lauf.stderr, /^\s+at /m);
  });
});

describe('Schutz des Zielordners', () => {
  const exportiereNach = (ziel, quelle = 'klein') => exportiere({ quelle: testquelle(quelle), ziel, browser });

  it('REQ-023: lässt bei einem Fehler die vorige Ausgabe unverändert', async () => {
    const ziel = path.join(arbeit, 'bestand');
    await exportiereNach(ziel);
    const vorher = await readFile(path.join(ziel, 'eins.html'), 'utf8');
    await assert.rejects(exportiereNach(ziel, 'fehler/diagramm'), /kaputt\.md/);
    assert.equal(await readFile(path.join(ziel, 'eins.html'), 'utf8'), vorher);
    assert.deepEqual((await readdir(arbeit)).filter((d) => d.startsWith('bestand')), ['bestand']);
  });

  it('REQ-022: ersetzt eine frühere Ausgabe vollständig und ohne Zwischendokument', async () => {
    const ziel = path.join(arbeit, 'erneut');
    await mkdir(ziel);
    await exportiereNach(ziel);
    await writeFile(path.join(ziel, 'alt.html'), 'alt');
    await exportiereNach(ziel);
    assert.deepEqual((await readdir(ziel)).sort(), ['.praesentation-export', 'eins.html', 'index.html', 'praesentation.pdf', 'style.css']);
  });

  it('REQ-022: lässt keine leere Seite, wenn die Übersicht nur Titel und Kapitelliste hat', async () => {
    const ziel = path.join(arbeit, 'ohne-leerseite');
    await exportiereNach(ziel);
    // Titelseite und ein Kapitel.
    assert.equal(await seitenzahl(ziel), 2);
  });

  it('REQ-023: ersetzt keinen Ordner mit fremdem Inhalt', async () => {
    const ziel = path.join(arbeit, 'fremd');
    await mkdir(ziel);
    await writeFile(path.join(ziel, 'wichtig.txt'), 'behalten');
    await assert.rejects(exportiereNach(ziel), /fremd/);
    assert.deepEqual(await readdir(ziel), ['wichtig.txt']);
  });
});
