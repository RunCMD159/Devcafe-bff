import assert from 'node:assert/strict';
import { readdir, readFile } from 'node:fs/promises';
import path from 'node:path';
import { describe, it } from 'node:test';
import {
  hatPlatzhalter, pruefeAktualitaet, pruefeEli5, pruefeQuellen, pruefeSeitenbestand, pruefeSupplyChain,
  pruefeVeralteteVerfahren, pruefeVertiefungen, pruefeVortragspfad, SEITEN, summeMinuten, zaehleSaetze, zaehleWoerter,
} from './inhaltsregeln.mjs';

const ORDNER = path.resolve(import.meta.dirname, '../../docs/praesentation');
const HEUTE = '2026-03-31';

// Jede Meldung muss mit dem Dateinamen beginnen und zum Muster passen.
const meldet = (fehler, datei, ...muster) => {
  assert.equal(fehler.length, muster.length, fehler.join('\n'));
  muster.forEach((m, i) => {
    assert.ok(fehler[i].startsWith(`${datei}: `), fehler[i]);
    assert.match(fehler[i], m);
  });
};

describe('Platzhalter-Vermerk', () => {
  it('erkennt den Vermerk nur als eigenen Kommentar', () => {
    assert.equal(hatPlatzhalter('# A\n<!-- status: platzhalter -->\n\nText.'), true);
    assert.equal(hatPlatzhalter('# A\n\nText.'), false);
    assert.equal(hatPlatzhalter('# A\n\n```\n<!-- status: platzhalter -->\n```\n'), false);
  });
});

describe('Seitenbestand', () => {
  it('REQ-002: meldet jede fehlende Seite', () => {
    assert.deepEqual(pruefeSeitenbestand(SEITEN), []);
    meldet(pruefeSeitenbestand(SEITEN.filter((s) => s !== 'glossar.md')), 'glossar.md', /fehlt/);
  });
});

describe('Vortragspfad', () => {
  const ABSCHNITTE = SEITEN.slice(0, 8);
  const tabelle = (zeilen) => `# Pfad\n\n| Abschnitt | Minuten |\n|---|---|\n${zeilen.join('\n')}\n`;
  const zeile = (datei, minuten = '5') => `| [Titel](${datei}) | ${minuten} |`;
  const gut = ABSCHNITTE.map((d) => zeile(d));
  const pruefe = (zeilen) => pruefeVortragspfad(tabelle(zeilen), SEITEN);

  it('REQ-002: nimmt einen vollständigen Pfad an', () => assert.deepEqual(pruefe(gut), []));

  it('REQ-002: verlangt die Tabelle', () => {
    meldet(pruefeVortragspfad('# Pfad\n\nText.', SEITEN), 'vortragspfad.md', /Tabelle.*Abschnitt.*Minuten/);
  });

  it('REQ-002: verlangt je Abschnitt eine positive ganze Minutenzahl', () => {
    for (const wert of ['', '0', '-1', '2,5', 'ca. 5']) {
      meldet(pruefe(gut.with(1, zeile(ABSCHNITTE[1], wert))), 'vortragspfad.md', /Minuten.*ganze Zahl/);
    }
  });

  it('REQ-002: verlangt je Abschnitt einen Link auf eine vorhandene Seite', () => {
    meldet(pruefe([...gut, '| Fragen | 5 |']), 'vortragspfad.md', /keinen Link.*Fragen/);
    meldet(pruefe([...gut, zeile('gibt-es-nicht.md')]), 'vortragspfad.md', /gibt-es-nicht\.md/);
  });

  it('REQ-002: führt keine Vertiefung im Pfad', () => {
    meldet(pruefe([...gut, zeile('vertiefung-ablaeufe.md')]), 'vortragspfad.md', /gehört nicht.*vertiefung-ablaeufe\.md/);
  });

  it('NFR-001: verlangt Übersicht und Kapitel 1 bis 7 genau einmal', () => {
    meldet(pruefe(gut.toSpliced(2, 1)), 'vortragspfad.md', /02-token-handler\.md.*genau einmal/);
    meldet(pruefe([...gut, zeile('README.md')]), 'vortragspfad.md', /README\.md.*genau einmal/);
  });

  it('NFR-001: verlangt die Reihenfolge der Übersicht', () => {
    meldet(pruefe(gut.with(1, gut[2]).with(2, gut[1])), 'vortragspfad.md', /Reihenfolge/);
  });

  it('NFR-001: summiert die Minuten ohne Obergrenze', () => {
    const lang = ABSCHNITTE.map((d) => zeile(d, '100'));
    assert.deepEqual(pruefe(lang), []);
    assert.equal(summeMinuten(tabelle(lang)), 800);
  });
});

describe('Veraltete Verfahren', () => {
  const seite = (zeilen) => `# A\n\n## Veraltete Verfahren\n\n| Verfahren | Status | Alternative |\n|---|---|---|\n${zeilen.join('\n')}\n`;
  const implicit = '| Implicit Grant | Veraltet | Authorization Code mit PKCE |';
  const passwort = '| Resource Owner Password Credentials Grant | **Veraltet** | Authorization Code mit PKCE |';
  const datei = '01-sicherheitsmechanismen.md';

  it('REQ-004: nimmt beide gekennzeichneten Verfahren an', () => {
    assert.deepEqual(pruefeVeralteteVerfahren(seite([implicit, passwort])), []);
  });

  it('REQ-004: verlangt Abschnitt und Tabelle', () => {
    meldet(pruefeVeralteteVerfahren('# A\n\nImplicit Grant ist veraltet.'), datei, /Tabelle.*Veraltete Verfahren/);
    const falscherAbschnitt = seite([implicit, passwort]).replace('## Veraltete Verfahren', '## Sonstiges');
    meldet(pruefeVeralteteVerfahren(falscherAbschnitt), datei, /Veraltete Verfahren/);
  });

  it('REQ-004: verlangt beide Verfahren', () => {
    meldet(pruefeVeralteteVerfahren(seite([implicit])), datei, /Password Credentials Grant.*fehlt/);
  });

  it('REQ-004: verlangt Status „Veraltet“ und eine Alternative', () => {
    const schlecht = ['| Implicit Grant | Aktuell | PKCE |', '| Resource Owner Password Credentials Grant | Veraltet | |'];
    meldet(pruefeVeralteteVerfahren(seite(schlecht)), datei, /Implicit Grant.*Veraltet/, /Password.*Alternative/);
    meldet(pruefeVeralteteVerfahren(seite(['| Implicit Grant | Nicht veraltet | – |', passwort])), datei, /Veraltet/, /Alternative/);
  });
});

describe('Satz- und Wortzählung', () => {
  it('REQ-013: zählt Sätze mit Punkt, Frage- und Ausrufezeichen', () => {
    assert.equal(zaehleSaetze('Eins. Zwei? Drei! „Vier.“ Fünf'), 5);
    assert.equal(zaehleSaetze(''), 0);
  });

  it('REQ-013: hält Abkürzungen nicht für ein Satzende', () => {
    assert.equal(zaehleSaetze('Er nutzt z. B. Cookies, d. h. keine Tokens bzw. nur Verweise, u.a. im BFF, ggf. auch mehr, vgl. Abschnitt 2.'), 1);
    assert.equal(zaehleSaetze('Er kennt Cookies, Tokens usw. und mehr.'), 1);
    assert.equal(zaehleSaetze('Er kennt Cookies, Tokens usw. Das reicht.'), 2);
  });

  it('REQ-013: erkennt Satzenden nach einzelnen Buchstaben, „usw.“ und Zahlen', () => {
    assert.equal(zaehleSaetze('Das ist Partei A. Das ist Partei B. Das ist Partei C. Eins. Zwei. Drei. Vier.'), 7);
    assert.equal(zaehleSaetze('Es gibt Cookies usw. Tokens liegen im BFF. Er nutzt Schritt 3. Browser sehen nichts.'), 4);
    assert.equal(zaehleSaetze('Am 3. Januar prüft der 2. Browser i. d. R. nichts.'), 1);
  });

  it('REQ-013: hält Ordnungs- und Dezimalzahlen nicht für ein Satzende', () => {
    assert.equal(zaehleSaetze('Im 3. Schritt nutzt er OAuth 2.0 und 1.5 Tokens.'), 1);
    assert.equal(zaehleSaetze('Er nimmt Schritt 3. Dann ist er fertig.'), 2);
    assert.equal(zaehleSaetze('Das gilt seit 2025. Heute auch.'), 2);
  });

  it('REQ-015: zählt Wörter ohne Markdown-Syntax und Linkziele', () => {
    assert.equal(zaehleWoerter('**Ein** [langer Text](https://example.org/a_b) – `code` <https://example.org>'), 4);
    assert.equal(zaehleWoerter('- eins\n- zwei\n\n| drei |\n|---|\n| vier |\n\n<!-- nicht mitzählen -->'), 4);
  });
});

describe('ELI5 und Alltagsvergleich', () => {
  const seite = (erklaerung, vergleich = 'Wie eine Garderobe.') => `# A\n\n## Einfach\n\n### ELI5: Token Handler\n\n${erklaerung}\n\n### Alltagsvergleich: Token Handler\n\n${vergleich}\n`;
  const pruefe = (markdown) => pruefeEli5(markdown, '02-token-handler.md', 'Token Handler');
  const datei = '02-token-handler.md';

  it('REQ-013: nimmt fünf Sätze mit Vergleich an', () => assert.deepEqual(pruefe(seite('A. B. C. D. E.')), []));

  it('REQ-013: lehnt mehr als fünf Sätze ab, auch als Liste', () => {
    meldet(pruefe(seite('Aa. Bb. Cc.\n\nDd. Ee. Ff.')), datei, /6 Sätze.*höchstens 5/);
    meldet(pruefe(seite('- a\n- b\n- c\n- d\n- e\n- f')), datei, /6 Sätze/);
  });

  it('REQ-013: verlangt Erklärung und Vergleich mit Text', () => {
    meldet(pruefe('# A\n\nText.'), datei, /„### ELI5: Token Handler“ fehlt/);
    meldet(pruefe(seite('')), datei, /ELI5.*kein Text/);
    meldet(pruefe(seite('A.', '')), datei, /Alltagsvergleich.*kein Text/);
  });

  it('REQ-013: verlangt den Vergleich direkt nach der Erklärung', () => {
    meldet(pruefe('### ELI5: Token Handler\n\nA.\n\n### Anderes\n\nB.'), datei, /Alltagsvergleich: Token Handler.*folgen/);
  });
});

describe('Supply Chain und Tests', () => {
  const seite = (text) => `# A\n\n## Supply Chain und Tests\n\n${text}\n\n## Danach\n\n${'viel '.repeat(200)}`;
  const gut = 'Für ein BFF sind Supply-Chain-Schutz und Tests wichtig.';
  const datei = '05-absicherungen.md';

  it('REQ-015: nimmt 150 Wörter an und zählt nur den Abschnitt', () => {
    assert.deepEqual(pruefeSupplyChain(seite(`${gut} ${'Wort '.repeat(142)}`)), []);
  });

  it('REQ-015: lehnt 151 Wörter ab, auch mit Unterabschnitt', () => {
    meldet(pruefeSupplyChain(seite(`${gut}\n\n### Mehr\n\n${'Wort '.repeat(142)}`)), datei, /151 Wörter.*höchstens 150/);
  });

  it('REQ-015: verlangt den Abschnitt', () => {
    meldet(pruefeSupplyChain('# A\n\nBFF, Supply Chain, Tests.'), datei, /„## Supply Chain und Tests“ fehlt/);
  });

  it('REQ-015: verlangt beide Themen und das BFF im Text', () => {
    meldet(pruefeSupplyChain(seite('Nichts davon.')), datei, /Supply Chain/, /Tests/, /BFF/);
  });
});

const quellen = (...zeilen) => `# Q\n\n| Kürzel | Quelle | Status | Geprüft am | Relevante Abschnitte |\n|---|---|---|---|---|\n${zeilen.join('\n')}\n`;
const quelle = ({ link = '[Titel](https://www.rfc-editor.org/rfc/rfc9700.html)', status = 'RFC', datum = HEUTE } = {}) => `| K | ${link} | ${status} | ${datum} | 2 |`;
const ENTWURF = '[Entwurf X](https://datatracker.ietf.org/doc/draft-ietf-oauth-v2-1-18/)';

describe('Quellenverzeichnis', () => {
  const pruefe = (...zeilen) => pruefeQuellen(quellen(...zeilen), HEUTE);
  const datei = 'quellen.md';

  it('REQ-018: nimmt Quellen und gekennzeichnete Entwürfe an', () => {
    assert.deepEqual(pruefe(quelle(), quelle({ link: ENTWURF, status: 'Entwurf, Version 18' })), []);
  });

  it('REQ-018: verlangt „Entwurf“ und die passende Version', () => {
    for (const status of ['RFC', 'Entwurf', 'Version 18', 'Entwurf, Version 17']) {
      meldet(pruefe(quelle({ link: ENTWURF, status })), datei, /Entwurf.*Version 18/);
    }
  });

  it('REQ-018: verlangt auch ohne Version im Link eine Versionsnummer', () => {
    const link = '[X](https://www.ietf.org/archive/id/draft-ietf-oauth-browser-based-apps)';
    meldet(pruefe(quelle({ link, status: 'Entwurf' })), datei, /Version/);
    assert.deepEqual(pruefe(quelle({ link, status: 'Entwurf, Version 3' })), []);
  });

  it('REQ-018: erkennt Entwürfe auch außerhalb von ietf.org', () => {
    for (const adresse of ['https://httpwg.org/http-extensions/draft-ietf-httpbis-rfc6265bis.html', 'https://www.rfc-editor.org/info/draft-ietf-x-03']) {
      meldet(pruefe(quelle({ link: `[X](${adresse})` })), datei, /Entwurf/);
    }
    assert.deepEqual(pruefe(quelle({ link: '[X](https://example.org/first-draft-notes)' })), []);
  });

  it('REQ-017: verlangt die Tabelle mit mindestens einer Quelle', () => {
    meldet(pruefeQuellen('# Q\n\nText.', HEUTE), datei, /Tabelle/);
    meldet(pruefe(), datei, /keine Quelle/);
  });

  it('REQ-017: verlangt einen https-Link mit Titel', () => {
    for (const link of ['Titel', '[](https://example.org)', '[Titel](http://example.org)', 'https://example.org']) {
      meldet(pruefe(quelle({ link })), datei, /Link mit Titel.*https/);
    }
  });

  it('REQ-017: verlangt ein echtes Prüfdatum, das nicht in der Zukunft liegt', () => {
    for (const datum of ['', '31.03.2026', '2026-02-30', '2026-13-01']) {
      meldet(pruefe(quelle({ datum })), datei, /Datum.*JJJJ-MM-TT/);
    }
    meldet(pruefe(quelle({ datum: '2026-04-01' })), datei, /Zukunft/);
  });
});

describe('Quellen-Aktualität', () => {
  const pruefe = (datum) => pruefeAktualitaet(quellen(quelle({ datum })), HEUTE);

  it('Quellen-Aktualität: nimmt ein 30 Tage altes Prüfdatum an', () => assert.deepEqual(pruefe('2026-03-01'), []));

  it('Quellen-Aktualität: lehnt ein 31 Tage altes Prüfdatum ab', () => meldet(pruefe('2026-02-28'), 'quellen.md', /31 Tage/));

  it('Quellen-Aktualität: lehnt fehlende und künftige Daten sowie eine fehlende Tabelle ab', () => {
    meldet(pruefe(''), 'quellen.md', /Datum/);
    meldet(pruefe('2026-04-01'), 'quellen.md', /Zukunft/);
    meldet(pruefeAktualitaet('# Q', HEUTE), 'quellen.md', /Tabelle/);
  });
});

describe('Vertiefungen', () => {
  it('REQ-002: verlangt auf Vertiefungsseiten die Kennzeichnung im Titel', () => {
    assert.deepEqual(pruefeVertiefungen('# Vertiefung: Abläufe', 'vertiefung-ablaeufe.md'), []);
    meldet(pruefeVertiefungen('# Abläufe', 'vertiefung-ablaeufe.md'), 'vertiefung-ablaeufe.md', /„Vertiefung:“/);
  });

  it('REQ-002: erlaubt Vertiefungen im Kapitel nur als „## Vertiefung: …“', () => {
    assert.deepEqual(pruefeVertiefungen('# A\n\n## Vertiefung: Details', 'a.md'), []);
    for (const ueberschrift of ['## Vertiefung', '### Vertiefung: Details', '## Details (Vertiefung)']) {
      meldet(pruefeVertiefungen(`# A\n\n${ueberschrift}`, 'a.md'), 'a.md', /## Vertiefung: …/);
    }
  });
});

// Die Regeln für die echten Seiten greifen erst, wenn der Platzhalter-Vermerk entfernt ist.
describe('Echte Seiten', () => {
  const heute = new Date().toLocaleDateString('sv-SE');
  const beiFertigerSeite = (name, datei, regel) => it(name, async (t) => {
    const markdown = await readFile(path.join(ORDNER, datei), 'utf8');
    if (hatPlatzhalter(markdown)) return t.skip(`${datei}: noch Platzhalter`);
    assert.deepEqual(regel(markdown, t), []);
  });

  it('REQ-002: alle Seiten sind vorhanden', async () => {
    assert.deepEqual(pruefeSeitenbestand(await readdir(ORDNER)), []);
  });

  beiFertigerSeite('REQ-002: der Vortragspfad nennt Link und Minuten je Abschnitt (NFR-001)', 'vortragspfad.md', (markdown, t) => {
    t.diagnostic(`Vortragspfad: ${summeMinuten(markdown)} Minuten (Richtwert 45)`);
    return pruefeVortragspfad(markdown, SEITEN);
  });
  beiFertigerSeite('REQ-004: veraltete Verfahren sind gekennzeichnet', '01-sicherheitsmechanismen.md', (m) => pruefeVeralteteVerfahren(m));
  for (const [datei, thema] of [
    ['01-sicherheitsmechanismen.md', 'Token-Diebstahl'], ['02-token-handler.md', 'Token Handler'], ['03-backend-for-frontend.md', 'Backend for Frontend'],
  ]) {
    beiFertigerSeite(`REQ-013: ${thema} hat ELI5 und Alltagsvergleich`, datei, (m) => pruefeEli5(m, datei, thema));
  }
  beiFertigerSeite('REQ-015: der Verweis auf Supply Chain und Tests ist kurz', '05-absicherungen.md', (m) => pruefeSupplyChain(m));
  beiFertigerSeite('REQ-018: das Quellenverzeichnis ist vollständig und kennzeichnet Entwürfe', 'quellen.md', (m) => pruefeQuellen(m, heute));
  beiFertigerSeite('NFR-007: alle Quellen wurden in den letzten 30 Tagen geprüft', 'quellen.md', (m) => pruefeAktualitaet(m, heute));
  for (const datei of SEITEN) {
    beiFertigerSeite(`REQ-002: Vertiefungen in ${datei} sind gekennzeichnet`, datei, (m) => pruefeVertiefungen(m, datei));
  }
});
