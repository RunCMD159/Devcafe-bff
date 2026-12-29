import assert from 'node:assert/strict';
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { after, before, describe, it } from 'node:test';
import { pathToFileURL } from 'node:url';
import { exportiere, pruefeBrowser, starteBrowser } from './export.mjs';

const QUELLE = path.join(import.meta.dirname, 'testquellen/durchstich');
const A4_PUNKTE = { breite: 595, hoehe: 842 };
const A4_INHALT_PX = Math.round(((210 - 2 * 15) / 25.4) * 96);
const MIN_SCHRIFT_PT = 8;

describe('Export des Durchstichs', () => {
  let browser;
  let ziel;
  let html;

  before(async () => {
    ziel = await mkdtemp(path.join(tmpdir(), 'praesentation-'));
    browser = await starteBrowser();
    await exportiere({ quelle: QUELLE, ziel, browser });
    html = await readFile(path.join(ziel, 'login.html'), 'utf8');
  });

  after(async () => {
    await browser?.close();
    if (ziel) await rm(ziel, { recursive: true, force: true });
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
