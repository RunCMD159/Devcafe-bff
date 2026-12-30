import assert from 'node:assert/strict';
import { readdir, readFile } from 'node:fs/promises';
import path from 'node:path';
import { describe, it } from 'node:test';
import {
  checkDeepDives, checkDeprecatedMethods, checkEli5, checkFreshness, checkPageInventory, checkSources,
  checkSupplyChain, checkTalkPath, countSentences, countWords, hasPlaceholder, PAGES, totalMinutes,
} from './content-rules.mjs';

const DOCS_DIR = path.resolve(import.meta.dirname, '../../docs/praesentation');
const TODAY = '2026-03-31';

// Every message must start with the file name and match the pattern.
const assertReports = (errors, file, ...patterns) => {
  assert.equal(errors.length, patterns.length, errors.join('\n'));
  patterns.forEach((m, i) => {
    assert.ok(errors[i].startsWith(`${file}: `), errors[i]);
    assert.match(errors[i], m);
  });
};

describe('Placeholder note', () => {
  it('recognises the note only as a standalone comment', () => {
    assert.equal(hasPlaceholder('# A\n<!-- status: platzhalter -->\n\nText.'), true);
    assert.equal(hasPlaceholder('# A\n\nText.'), false);
    assert.equal(hasPlaceholder('# A\n\n```\n<!-- status: platzhalter -->\n```\n'), false);
  });
});

describe('Page inventory', () => {
  it('REQ-002: reports every missing page', () => {
    assert.deepEqual(checkPageInventory(PAGES), []);
    assertReports(checkPageInventory(PAGES.filter((p) => p !== 'glossar.md')), 'glossar.md', /fehlt/);
  });
});

describe('Talk path', () => {
  const SECTIONS = PAGES.slice(0, 8);
  const table = (rows) => `# Pfad\n\n| Abschnitt | Minuten |\n|---|---|\n${rows.join('\n')}\n`;
  const row = (file, minutes = '5') => `| [Titel](${file}) | ${minutes} |`;
  const valid = SECTIONS.map((f) => row(f));
  const check = (rows) => checkTalkPath(table(rows), PAGES);

  it('REQ-002: accepts a complete path', () => assert.deepEqual(check(valid), []));

  it('REQ-002: requires the table', () => {
    assertReports(checkTalkPath('# Pfad\n\nText.', PAGES), 'vortragspfad.md', /Tabelle.*Abschnitt.*Minuten/);
  });

  it('REQ-002: requires a positive integer number of minutes per section', () => {
    for (const value of ['', '0', '-1', '2,5', 'ca. 5']) {
      assertReports(check(valid.with(1, row(SECTIONS[1], value))), 'vortragspfad.md', /Minuten.*ganze Zahl/);
    }
  });

  it('REQ-002: requires a link to an existing page per section', () => {
    assertReports(check([...valid, '| Fragen | 5 |']), 'vortragspfad.md', /keinen Link.*Fragen/);
    assertReports(check([...valid, row('gibt-es-nicht.md')]), 'vortragspfad.md', /gibt-es-nicht\.md/);
  });

  it('REQ-002: keeps deep dives out of the path', () => {
    assertReports(check([...valid, row('vertiefung-ablaeufe.md')]), 'vortragspfad.md', /gehört nicht.*vertiefung-ablaeufe\.md/);
  });

  it('NFR-001: requires overview and chapters 1 to 7 exactly once', () => {
    assertReports(check(valid.toSpliced(2, 1)), 'vortragspfad.md', /02-token-handler\.md.*genau einmal/);
    assertReports(check([...valid, row('README.md')]), 'vortragspfad.md', /README\.md.*genau einmal/);
  });

  it('NFR-001: requires the order of the overview', () => {
    assertReports(check(valid.with(1, valid[2]).with(2, valid[1])), 'vortragspfad.md', /Reihenfolge/);
  });

  it('NFR-001: sums the minutes without an upper limit', () => {
    const long = SECTIONS.map((f) => row(f, '100'));
    assert.deepEqual(check(long), []);
    assert.equal(totalMinutes(table(long)), 800);
  });
});

describe('Deprecated methods', () => {
  const page = (rows) => `# A\n\n## Veraltete Verfahren\n\n| Verfahren | Status | Alternative |\n|---|---|---|\n${rows.join('\n')}\n`;
  const implicit = '| Implicit Grant | Veraltet | Authorization Code mit PKCE |';
  const password = '| Resource Owner Password Credentials Grant | **Veraltet** | Authorization Code mit PKCE |';
  const file = '01-sicherheitsmechanismen.md';

  it('REQ-004: accepts both marked methods', () => {
    assert.deepEqual(checkDeprecatedMethods(page([implicit, password])), []);
  });

  it('REQ-004: requires section and table', () => {
    assertReports(checkDeprecatedMethods('# A\n\nImplicit Grant ist veraltet.'), file, /Tabelle.*Veraltete Verfahren/);
    const wrongSection = page([implicit, password]).replace('## Veraltete Verfahren', '## Sonstiges');
    assertReports(checkDeprecatedMethods(wrongSection), file, /Veraltete Verfahren/);
  });

  it('REQ-004: requires both methods', () => {
    assertReports(checkDeprecatedMethods(page([implicit])), file, /Password Credentials Grant.*fehlt/);
  });

  it('REQ-004: requires status „Veraltet“ and an alternative', () => {
    const bad = ['| Implicit Grant | Aktuell | PKCE |', '| Resource Owner Password Credentials Grant | Veraltet | |'];
    assertReports(checkDeprecatedMethods(page(bad)), file, /Implicit Grant.*Veraltet/, /Password.*Alternative/);
    assertReports(checkDeprecatedMethods(page(['| Implicit Grant | Nicht veraltet | – |', password])), file, /Veraltet/, /Alternative/);
  });
});

describe('Sentence and word counting', () => {
  it('REQ-013: counts sentences ending in period, question and exclamation mark', () => {
    assert.equal(countSentences('Eins. Zwei? Drei! „Vier.“ Fünf'), 5);
    assert.equal(countSentences(''), 0);
  });

  it('REQ-013: does not treat abbreviations as a sentence end', () => {
    assert.equal(countSentences('Er nutzt z. B. Cookies, d. h. keine Tokens bzw. nur Verweise, u.a. im BFF, ggf. auch mehr, vgl. Abschnitt 2.'), 1);
    assert.equal(countSentences('Er kennt Cookies, Tokens usw. und mehr.'), 1);
    assert.equal(countSentences('Er kennt Cookies, Tokens usw. Das reicht.'), 2);
  });

  it('REQ-013: recognises sentence ends after single letters, „usw.“ and numbers', () => {
    assert.equal(countSentences('Das ist Partei A. Das ist Partei B. Das ist Partei C. Eins. Zwei. Drei. Vier.'), 7);
    assert.equal(countSentences('Es gibt Cookies usw. Tokens liegen im BFF. Er nutzt Schritt 3. Browser sehen nichts.'), 4);
    assert.equal(countSentences('Am 3. Januar prüft der 2. Browser i. d. R. nichts.'), 1);
  });

  it('REQ-013: does not treat ordinal and decimal numbers as a sentence end', () => {
    assert.equal(countSentences('Im 3. Schritt nutzt er OAuth 2.0 und 1.5 Tokens.'), 1);
    assert.equal(countSentences('Er nimmt Schritt 3. Dann ist er fertig.'), 2);
    assert.equal(countSentences('Das gilt seit 2025. Heute auch.'), 2);
  });

  it('REQ-015: counts words without Markdown syntax and link targets', () => {
    assert.equal(countWords('**Ein** [langer Text](https://example.org/a_b) – `code` <https://example.org>'), 4);
    assert.equal(countWords('- eins\n- zwei\n\n| drei |\n|---|\n| vier |\n\n<!-- nicht mitzählen -->'), 4);
  });
});

describe('ELI5 and everyday analogy', () => {
  const page = (explanation, analogy = 'Wie eine Garderobe.') => `# A\n\n## Einfach\n\n### ELI5: Token Handler\n\n${explanation}\n\n### Alltagsvergleich: Token Handler\n\n${analogy}\n`;
  const check = (markdown) => checkEli5(markdown, '02-token-handler.md', 'Token Handler');
  const file = '02-token-handler.md';

  it('REQ-013: accepts five sentences with an analogy', () => assert.deepEqual(check(page('A. B. C. D. E.')), []));

  it('REQ-013: rejects more than five sentences, also as a list', () => {
    assertReports(check(page('Aa. Bb. Cc.\n\nDd. Ee. Ff.')), file, /6 Sätze.*höchstens 5/);
    assertReports(check(page('- a\n- b\n- c\n- d\n- e\n- f')), file, /6 Sätze/);
  });

  it('REQ-013: requires explanation and analogy with text', () => {
    assertReports(check('# A\n\nText.'), file, /„### ELI5: Token Handler“ fehlt/);
    assertReports(check(page('')), file, /ELI5.*kein Text/);
    assertReports(check(page('A.', '')), file, /Alltagsvergleich.*kein Text/);
  });

  it('REQ-013: requires the analogy directly after the explanation', () => {
    assertReports(check('### ELI5: Token Handler\n\nA.\n\n### Anderes\n\nB.'), file, /Alltagsvergleich: Token Handler.*folgen/);
  });
});

describe('Supply chain and tests', () => {
  const page = (text) => `# A\n\n## Supply Chain und Tests\n\n${text}\n\n## Danach\n\n${'viel '.repeat(200)}`;
  const valid = 'Für ein BFF sind Supply-Chain-Schutz und Tests wichtig.';
  const file = '05-absicherungen.md';

  it('REQ-015: accepts 150 words and counts only the section', () => {
    assert.deepEqual(checkSupplyChain(page(`${valid} ${'Wort '.repeat(142)}`)), []);
  });

  it('REQ-015: rejects 151 words, also with a subsection', () => {
    assertReports(checkSupplyChain(page(`${valid}\n\n### Mehr\n\n${'Wort '.repeat(142)}`)), file, /151 Wörter.*höchstens 150/);
  });

  it('REQ-015: requires the section', () => {
    assertReports(checkSupplyChain('# A\n\nBFF, Supply Chain, Tests.'), file, /„## Supply Chain und Tests“ fehlt/);
  });

  it('REQ-015: requires both topics and the BFF in the text', () => {
    assertReports(checkSupplyChain(page('Nichts davon.')), file, /Supply Chain/, /Tests/, /BFF/);
  });
});

const sources = (...rows) => `# Q\n\n| Kürzel | Quelle | Status | Geprüft am | Relevante Abschnitte |\n|---|---|---|---|---|\n${rows.join('\n')}\n`;
const source = ({ link = '[Titel](https://www.rfc-editor.org/rfc/rfc9700.html)', status = 'RFC', date = TODAY } = {}) => `| K | ${link} | ${status} | ${date} | 2 |`;
const DRAFT = '[Entwurf X](https://datatracker.ietf.org/doc/draft-ietf-oauth-v2-1-18/)';

describe('Source list', () => {
  const check = (...rows) => checkSources(sources(...rows), TODAY);
  const file = 'quellen.md';

  it('REQ-018: accepts sources and marked drafts', () => {
    assert.deepEqual(check(source(), source({ link: DRAFT, status: 'Entwurf, Version 18' })), []);
  });

  it('REQ-018: requires „Entwurf“ and the matching version', () => {
    for (const status of ['RFC', 'Entwurf', 'Version 18', 'Entwurf, Version 17']) {
      assertReports(check(source({ link: DRAFT, status })), file, /Entwurf.*Version 18/);
    }
  });

  it('REQ-018: requires a version number even without one in the link', () => {
    const link = '[X](https://www.ietf.org/archive/id/draft-ietf-oauth-browser-based-apps)';
    assertReports(check(source({ link, status: 'Entwurf' })), file, /Version/);
    assert.deepEqual(check(source({ link, status: 'Entwurf, Version 3' })), []);
  });

  it('REQ-018: recognises drafts outside ietf.org too', () => {
    for (const url of ['https://httpwg.org/http-extensions/draft-ietf-httpbis-rfc6265bis.html', 'https://www.rfc-editor.org/info/draft-ietf-x-03']) {
      assertReports(check(source({ link: `[X](${url})` })), file, /Entwurf/);
    }
    assert.deepEqual(check(source({ link: '[X](https://example.org/first-draft-notes)' })), []);
  });

  it('REQ-017: requires the table with at least one source', () => {
    assertReports(checkSources('# Q\n\nText.', TODAY), file, /Tabelle/);
    assertReports(check(), file, /keine Quelle/);
  });

  it('REQ-017: requires an https link with a title', () => {
    for (const link of ['Titel', '[](https://example.org)', '[Titel](http://example.org)', 'https://example.org']) {
      assertReports(check(source({ link })), file, /Link mit Titel.*https/);
    }
  });

  it('REQ-017: requires a real check date that is not in the future', () => {
    for (const date of ['', '31.03.2026', '2026-02-30', '2026-13-01']) {
      assertReports(check(source({ date })), file, /Datum.*JJJJ-MM-TT/);
    }
    assertReports(check(source({ date: '2026-04-01' })), file, /Zukunft/);
  });
});

describe('Source freshness', () => {
  const check = (date) => checkFreshness(sources(source({ date })), TODAY);

  it('Source freshness: accepts a check date 30 days old', () => assert.deepEqual(check('2026-03-01'), []));

  it('Source freshness: rejects a check date 31 days old', () => assertReports(check('2026-02-28'), 'quellen.md', /31 Tage/));

  it('Source freshness: rejects missing and future dates and a missing table', () => {
    assertReports(check(''), 'quellen.md', /Datum/);
    assertReports(check('2026-04-01'), 'quellen.md', /Zukunft/);
    assertReports(checkFreshness('# Q', TODAY), 'quellen.md', /Tabelle/);
  });
});

describe('Deep dives', () => {
  it('REQ-002: requires the marker in the title on deep dive pages', () => {
    assert.deepEqual(checkDeepDives('# Vertiefung: Abläufe', 'vertiefung-ablaeufe.md'), []);
    assertReports(checkDeepDives('# Abläufe', 'vertiefung-ablaeufe.md'), 'vertiefung-ablaeufe.md', /„Vertiefung:“/);
  });

  it('REQ-002: allows deep dives inside a chapter only as „## Vertiefung: …“', () => {
    assert.deepEqual(checkDeepDives('# A\n\n## Vertiefung: Details', 'a.md'), []);
    for (const heading of ['## Vertiefung', '### Vertiefung: Details', '## Details (Vertiefung)']) {
      assertReports(checkDeepDives(`# A\n\n${heading}`, 'a.md'), 'a.md', /## Vertiefung: …/);
    }
  });
});

// The rules for the real pages apply only once the placeholder note has been removed.
describe('Real pages', () => {
  const today = new Date().toLocaleDateString('sv-SE');
  const whenPageIsFinished = (name, file, rule) => it(name, async (t) => {
    const markdown = await readFile(path.join(DOCS_DIR, file), 'utf8');
    if (hasPlaceholder(markdown)) return t.skip(`${file}: noch Platzhalter`);
    assert.deepEqual(rule(markdown, t), []);
  });

  it('REQ-002: all pages are present', async () => {
    assert.deepEqual(checkPageInventory(await readdir(DOCS_DIR)), []);
  });

  whenPageIsFinished('REQ-002: the talk path states link and minutes per section (NFR-001)', 'vortragspfad.md', (markdown, t) => {
    t.diagnostic(`Vortragspfad: ${totalMinutes(markdown)} Minuten (Richtwert 45)`);
    return checkTalkPath(markdown, PAGES);
  });
  whenPageIsFinished('REQ-004: deprecated methods are marked', '01-sicherheitsmechanismen.md', (m) => checkDeprecatedMethods(m));
  for (const [file, topic] of [
    ['01-sicherheitsmechanismen.md', 'Token-Diebstahl'], ['02-token-handler.md', 'Token Handler'], ['03-backend-for-frontend.md', 'Backend for Frontend'],
  ]) {
    whenPageIsFinished(`REQ-013: ${topic} has ELI5 and everyday analogy`, file, (m) => checkEli5(m, file, topic));
  }
  whenPageIsFinished('REQ-015: the reference to supply chain and tests is short', '05-absicherungen.md', (m) => checkSupplyChain(m));
  whenPageIsFinished('REQ-018: the source list is complete and marks drafts', 'quellen.md', (m) => checkSources(m, today));
  whenPageIsFinished('NFR-007: all sources were checked within the last 30 days', 'quellen.md', (m) => checkFreshness(m, today));
  for (const file of PAGES) {
    whenPageIsFinished(`REQ-002: deep dives in ${file} are marked`, file, (m) => checkDeepDives(m, file));
  }
});
