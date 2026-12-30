// Checkable content rules as pure functions: Markdown text in, list of error messages out.
// They apply to a page only once its note „<!-- status: platzhalter -->“ has been removed.
//
// Conventions between texts and rules:
//   ELI5 (REQ-013):     „### ELI5: <Thema>“, text of at most 5 sentences, directly followed by „### Alltagsvergleich: <Thema>“, text.
//                       Topics: „Token-Diebstahl“ (01), „Token Handler“ (02), „Backend for Frontend“ (03).
//   Deprecated (REQ-004): in 01 „## Veraltete Verfahren“ with table | Verfahren | Status | Alternative |,
//                       Status contains „Veraltet“, Alternative is filled in.
//   Reference (REQ-015): in 05 „## Supply Chain und Tests“, at most 150 words, names supply chain, tests and BFF.
//   Path (REQ-002):     vortragspfad.md with table | Abschnitt | Minuten |, per row a link to a page and a positive
//                       integer; README.md and 01 to 07 exactly once each in this order (the sum is informational only).
//   Sources (REQ-018):  quellen.md with table | Kürzel | Quelle | Status | Geprüft am | Relevante Abschnitte |,
//                       Quelle as an https link with title, date as YYYY-MM-DD; Internet-Draft: „Entwurf, Version NN“.
//   Deep dive:          vertiefung-*.md with h1 „Vertiefung: …“, inside a chapter „## Vertiefung: …“.
import { Marked } from 'marked';

const CHAPTERS = [
  '01-sicherheitsmechanismen.md', '02-token-handler.md', '03-backend-for-frontend.md', '04-entscheidungshilfe.md',
  '05-absicherungen.md', '06-mobile-apps.md', '07-live-demo.md',
];
const TALK_PATH = ['README.md', ...CHAPTERS];
export const PAGES = [...TALK_PATH, 'vertiefung-ablaeufe.md', 'vortragspfad.md', 'glossar.md', 'quellen.md'];

const MAX_SENTENCES = 5;
const MAX_WORDS = 150;
const MAX_AGE_DAYS = 30;
const DEPRECATED_METHODS = ['Implicit Grant', 'Resource Owner Password Credentials Grant'];
const SOURCE_COLUMNS = ['Kürzel', 'Quelle', 'Status', 'Geprüft am', 'Relevante Abschnitte'];

const lex = (markdown) => new Marked().lexer(markdown);

export const hasPlaceholder = (markdown) => lex(markdown).some((t) => t.type === 'html' && /^<!--\s*status:\s*platzhalter\s*-->$/.test(t.text.trim()));

// Visible text without Markdown syntax, link targets and comments.
function plainText(token) {
  if (token.type === 'html') return '';
  if (token.type === 'br') return ' ';
  // For bare addresses the text is the link target itself.
  if (token.type === 'link' && (token.text === token.href || token.href === `mailto:${token.text}`)) return '';
  return token.tokens ? token.tokens.map(plainText).join('') : token.text ?? '';
}

// One text per paragraph, list item or table cell, so nothing sticks together.
function textBlocks(tokens) {
  return tokens.flatMap((t) => {
    if (t.type === 'list') return t.items.flatMap((i) => textBlocks(i.tokens));
    if (t.type === 'blockquote') return textBlocks(t.tokens);
    if (t.type === 'table') return [...t.header, ...t.rows.flat()].map((cell) => cell.tokens.map(plainText).join(''));
    return [plainText(t)];
  }).filter((text) => text.trim());
}

// Periods after these abbreviations do not end a sentence. Single letters only count within these fixed combinations.
const FIXED_ABBREVIATION = /(?<![\p{L}\p{N}])(?:z\. ?B|d\. ?h|u\. ?a|o\. ?ä|v\. ?a|z\. ?T|u\. ?U|s\. ?o|s\. ?u|i\. ?d\. ?R|bzw|ca|vgl|ggf|sog|inkl|evtl|Nr|Abs|Abschn)\./giu;
const MONTH = 'Januar|Februar|März|April|Mai|Juni|Juli|August|September|Oktober|November|Dezember';
// Ordinal number: before a month or after article and preposition („der 2. Schritt“), but not „Schritt 3. Danach“.
const ORDINAL = new RegExp(`(?<!\\p{L})(?:(?:der|die|das|den|dem|des|am|im|zum|zur|vom|beim|ab|bis|ein|eine|einem|einen|jeder|jedes|jede)\\s+\\d{1,2}|\\d{1,2}(?=\\.\\s+(?:${MONTH})(?!\\p{L})))\\.`, 'giu');

export function countSentences(text) {
  const withoutPeriods = (match) => match.replaceAll('.', '');
  const cleaned = text.replace(FIXED_ABBREVIATION, withoutPeriods).replace(ORDINAL, withoutPeriods);
  let count = 0;
  let begin = 0;
  for (const end of cleaned.matchAll(/[.!?…]+["“”»«)\]]*(?=\s|$)/gu)) {
    const after = end.index + end[0].length;
    // Lower case continues the same sentence, e.g. after „usw.“ or „etc.“.
    if (/^\s+\p{Ll}/u.test(cleaned.slice(after))) continue;
    count += 1;
    begin = after;
  }
  // A remainder without punctuation counts as a sentence.
  return count + (/[\p{L}\p{N}]/u.test(cleaned.slice(begin)) ? 1 : 0);
}

const wordCount = (blocks) => blocks.join(' ').split(/\s+/).filter((w) => /[\p{L}\p{N}]/u.test(w)).length;
export const countWords = (markdown) => wordCount(textBlocks(lex(markdown)));

const isHeading = (token, depth, title) => token.type === 'heading' && token.depth === depth && plainText(token).trim() === title;

// Content below a heading up to the next one of the same or a higher level; null if it is missing.
function section(tokens, depth, title) {
  const start = tokens.findIndex((t) => isHeading(t, depth, title));
  if (start < 0) return null;
  const after = tokens.slice(start + 1);
  const end = after.findIndex((t) => t.type === 'heading' && t.depth <= depth);
  return end < 0 ? after : after.slice(0, end);
}

// Rows of the first table with exactly these columns, as objects keyed by column name.
function tableRows(tokens, columns) {
  const match = tokens.find((t) => t.type === 'table' && t.header.map((h) => plainText(h).trim()).join('|') === columns.join('|'));
  return match?.rows.map((row) => Object.fromEntries(columns.map((c, i) => [c, { text: plainText(row[i]).trim(), tokens: row[i].tokens }])));
}

const links = (tokens) => tokens.flatMap((t) => (t.type === 'link' ? [t] : links(t.tokens ?? [])));
const tableName = (columns) => `| ${columns.join(' | ')} |`;

export const checkPageInventory = (present) => PAGES.filter((p) => !present.includes(p)).map((p) => `${p}: Seite fehlt`);

export function checkEli5(markdown, file, topic) {
  const tokens = lex(markdown).filter((t) => t.type !== 'space');
  const eli5 = `ELI5: ${topic}`;
  const analogy = `Alltagsvergleich: ${topic}`;
  const explanation = section(tokens, 3, eli5);
  if (!explanation) return [`${file}: Überschrift „### ${eli5}“ fehlt`];
  const errors = [];
  const sentences = textBlocks(explanation).reduce((sum, block) => sum + countSentences(block), 0);
  if (!sentences) errors.push(`${file}: unter „### ${eli5}“ steht kein Text`);
  if (sentences > MAX_SENTENCES) errors.push(`${file}: „### ${eli5}“ hat ${sentences} Sätze, erlaubt sind höchstens ${MAX_SENTENCES}`);
  const start = tokens.findIndex((t) => isHeading(t, 3, eli5));
  const following = tokens.slice(start + 1).find((t) => t.type === 'heading');
  if (!following || !isHeading(following, 3, analogy)) {
    errors.push(`${file}: auf „### ${eli5}“ muss „### ${analogy}“ folgen`);
  } else if (!textBlocks(section(tokens, 3, analogy)).length) {
    errors.push(`${file}: unter „### ${analogy}“ steht kein Text`);
  }
  return errors;
}

export function checkDeprecatedMethods(markdown, file = CHAPTERS[0]) {
  const columns = ['Verfahren', 'Status', 'Alternative'];
  const rows = tableRows(section(lex(markdown), 2, 'Veraltete Verfahren') ?? [], columns);
  if (!rows) return [`${file}: Tabelle ${tableName(columns)} unter „## Veraltete Verfahren“ fehlt`];
  return DEPRECATED_METHODS.flatMap((method) => {
    const row = rows.find((r) => r.Verfahren.text.toLowerCase().includes(method.toLowerCase()));
    if (!row) return [`${file}: ${method} fehlt in der Tabelle der veralteten Verfahren`];
    const errors = [];
    if (!/(?<!nicht )veraltet/i.test(row.Status.text)) errors.push(`${file}: ${method}: Status muss „Veraltet“ enthalten`);
    if (!/[\p{L}\p{N}]/u.test(row.Alternative.text)) errors.push(`${file}: ${method}: Alternative fehlt`);
    return errors;
  });
}

export function checkSupplyChain(markdown, file = CHAPTERS[4]) {
  const title = 'Supply Chain und Tests';
  const content = section(lex(markdown), 2, title);
  if (!content) return [`${file}: Abschnitt „## ${title}“ fehlt`];
  const blocks = textBlocks(content);
  const text = blocks.join(' ');
  const errors = [['Supply Chain', /supply[- ]chain/i], ['Tests', /test/i], ['das BFF', /\bBFF|Backend for Frontend/i]]
    .filter(([, pattern]) => !pattern.test(text))
    .map(([topic]) => `${file}: „## ${title}“ nennt ${topic} nicht`);
  const count = wordCount(blocks);
  if (count > MAX_WORDS) errors.push(`${file}: „## ${title}“ hat ${count} Wörter, erlaubt sind höchstens ${MAX_WORDS}`);
  return errors;
}

const PATH_COLUMNS = ['Abschnitt', 'Minuten'];
const pathRows = (markdown) => tableRows(lex(markdown), PATH_COLUMNS);
const minutes = (row) => (/^[1-9]\d*$/.test(row.Minuten.text) ? Number(row.Minuten.text) : 0);

export const totalMinutes = (markdown) => (pathRows(markdown) ?? []).reduce((sum, r) => sum + minutes(r), 0);

export function checkTalkPath(markdown, present, file = 'vortragspfad.md') {
  const rows = pathRows(markdown);
  if (!rows) return [`${file}: Tabelle ${tableName(PATH_COLUMNS)} fehlt`];
  const errors = [];
  const targets = [];
  for (const row of rows) {
    const { text } = row.Abschnitt;
    const link = links(row.Abschnitt.tokens)[0];
    const target = link?.href.replace(/^\.\//, '').replace(/#.*$/, '');
    if (!link) errors.push(`${file}: Abschnitt hat keinen Link auf eine Seite: ${text}`);
    else if (!present.includes(target)) errors.push(`${file}: Link auf unbekannte Seite: ${link.href}`);
    else if (!TALK_PATH.includes(target)) errors.push(`${file}: gehört nicht in den Vortragspfad: ${target}`);
    else targets.push(target);
    if (!minutes(row)) errors.push(`${file}: Minuten müssen eine positive ganze Zahl sein: ${text}`);
  }
  // Check order and completeness only once the rows themselves are correct, otherwise errors follow from errors.
  if (errors.length) return errors;
  const wrong = TALK_PATH.filter((page) => targets.filter((t) => t === page).length !== 1);
  if (wrong.length) return wrong.map((page) => `${file}: ${page} muss genau einmal vorkommen`);
  if (targets.join() !== TALK_PATH.join()) return [`${file}: Reihenfolge muss Übersicht, dann Kapitel 1 bis 7 sein`];
  return [];
}

// Real calendar date in YYYY-MM-DD format; „2026-02-30“ shifts during conversion and is detected that way.
function isDate(text) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(text)) return false;
  const time = new Date(`${text}T00:00:00Z`);
  return !Number.isNaN(time.getTime()) && time.toISOString().startsWith(text);
}

// Message about the check date, or null.
function dateError(text, today) {
  if (!isDate(text)) return `Datum muss ein echtes Datum im Format JJJJ-MM-TT sein: „${text}“`;
  return text > today ? `Prüfdatum liegt in der Zukunft: ${text}` : null;
}

function draftError(href, status) {
  const url = new URL(href);
  // Drafts are also hosted on httpwg.org, rfc-editor.org or github.io; their name always starts with „draft-“.
  if (!/\/draft-[a-z0-9]+-/i.test(url.pathname)) return null;
  const version = url.pathname.match(/draft-[a-z0-9-]*?[-/](\d{2})(?=$|[/.])/i)?.[1];
  const stated = status.match(/Version\s+(\d+)/)?.[1];
  const matches = stated !== undefined && (version === undefined || Number(stated) === Number(version));
  if (status.includes('Entwurf') && matches) return null;
  return `Internet-Draft braucht den Status „Entwurf, Version ${version ? Number(version) : 'NN'}“`;
}

function sourceRows(markdown, file) {
  const rows = tableRows(lex(markdown), SOURCE_COLUMNS);
  if (!rows) return { errors: [`${file}: Tabelle ${tableName(SOURCE_COLUMNS)} fehlt`] };
  return rows.length ? { rows } : { errors: [`${file}: Tabelle enthält keine Quelle`] };
}

const rowName = (row) => row.Kürzel.text || row.Quelle.text;

export function checkSources(markdown, today, file = 'quellen.md') {
  const { rows, errors } = sourceRows(markdown, file);
  if (errors) return errors;
  return rows.flatMap((row) => {
    const messages = [];
    const link = links(row.Quelle.tokens)[0];
    const title = link ? plainText(link).trim() : '';
    if (!title || !/^https:\/\//.test(link.href) || !URL.canParse(link.href)) messages.push('Quelle muss ein Link mit Titel auf https sein');
    else messages.push(draftError(link.href, row.Status.text));
    messages.push(dateError(row['Geprüft am'].text, today));
    return messages.filter(Boolean).map((m) => `${file}: ${rowName(row)}: ${m}`);
  });
}

export function checkFreshness(markdown, today, file = 'quellen.md') {
  const { rows, errors } = sourceRows(markdown, file);
  if (errors) return errors;
  return rows.flatMap((row) => {
    const date = row['Geprüft am'].text;
    const days = (Date.parse(today) - Date.parse(date)) / 86_400_000;
    const message = dateError(date, today)
      ?? (days > MAX_AGE_DAYS ? `zuletzt vor ${days} Tagen geprüft, erlaubt sind höchstens ${MAX_AGE_DAYS}` : null);
    return message ? [`${file}: ${rowName(row)}: ${message}`] : [];
  });
}

export function checkDeepDives(markdown, file) {
  const headings = lex(markdown).filter((t) => t.type === 'heading').map((t) => ({ depth: t.depth, text: plainText(t).trim() }));
  const errors = [];
  const ownPage = file.startsWith('vertiefung-');
  if (ownPage && !headings.some((h) => h.depth === 1 && h.text.startsWith('Vertiefung: '))) {
    errors.push(`${file}: Titel muss mit „Vertiefung:“ beginnen`);
  }
  for (const { depth, text } of headings) {
    if (!/\bVertiefung\b/i.test(text) || (ownPage && depth === 1)) continue;
    if (depth !== 2 || !/^Vertiefung: \S/.test(text)) errors.push(`${file}: Vertiefung nur als „## Vertiefung: …“ kennzeichnen: ${text}`);
  }
  return errors;
}
