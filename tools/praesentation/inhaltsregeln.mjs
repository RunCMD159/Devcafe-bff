// Prüfbare Inhaltsregeln als reine Funktionen: Markdown-Text hinein, Liste von Fehlermeldungen heraus.
// Sie gelten für eine Seite erst, wenn ihr Vermerk „<!-- status: platzhalter -->“ entfernt ist.
//
// Vereinbarungen zwischen Texten und Regeln:
//   ELI5 (REQ-013):     „### ELI5: <Thema>“, Text mit höchstens 5 Sätzen, direkt danach „### Alltagsvergleich: <Thema>“, Text.
//                       Themen: „Token-Diebstahl“ (01), „Token Handler“ (02), „Backend for Frontend“ (03).
//   Veraltet (REQ-004): in 01 „## Veraltete Verfahren“ mit Tabelle | Verfahren | Status | Alternative |,
//                       Status enthält „Veraltet“, Alternative ist ausgefüllt.
//   Verweis (REQ-015):  in 05 „## Supply Chain und Tests“, höchstens 150 Wörter, nennt Supply Chain, Tests und BFF.
//   Pfad (REQ-002):     vortragspfad.md mit Tabelle | Abschnitt | Minuten |, je Zeile Link auf eine Seite und positive
//                       ganze Zahl; README.md und 01 bis 07 je genau einmal in dieser Reihenfolge (Summe nur Hinweis).
//   Quellen (REQ-018):  quellen.md mit Tabelle | Kürzel | Quelle | Status | Geprüft am | Relevante Abschnitte |,
//                       Quelle als https-Link mit Titel, Datum als JJJJ-MM-TT; Internet-Draft: „Entwurf, Version NN“.
//   Vertiefung:         vertiefung-*.md mit h1 „Vertiefung: …“, im Kapitel „## Vertiefung: …“.
import { Marked } from 'marked';

const KAPITEL = [
  '01-sicherheitsmechanismen.md', '02-token-handler.md', '03-backend-for-frontend.md', '04-entscheidungshilfe.md',
  '05-absicherungen.md', '06-mobile-apps.md', '07-live-demo.md',
];
const PFAD = ['README.md', ...KAPITEL];
export const SEITEN = [...PFAD, 'vertiefung-ablaeufe.md', 'vortragspfad.md', 'glossar.md', 'quellen.md'];

const MAX_SAETZE = 5;
const MAX_WOERTER = 150;
const MAX_ALTER_TAGE = 30;
const VERALTETE_VERFAHREN = ['Implicit Grant', 'Resource Owner Password Credentials Grant'];
const QUELLEN_SPALTEN = ['Kürzel', 'Quelle', 'Status', 'Geprüft am', 'Relevante Abschnitte'];

const lies = (markdown) => new Marked().lexer(markdown);

export const hatPlatzhalter = (markdown) => lies(markdown).some((t) => t.type === 'html' && /^<!--\s*status:\s*platzhalter\s*-->$/.test(t.text.trim()));

// Sichtbarer Text ohne Markdown-Syntax, Linkziele und Kommentare.
function klartext(token) {
  if (token.type === 'html') return '';
  if (token.type === 'br') return ' ';
  // Bei nackten Adressen ist der Text das Linkziel selbst.
  if (token.type === 'link' && (token.text === token.href || token.href === `mailto:${token.text}`)) return '';
  return token.tokens ? token.tokens.map(klartext).join('') : token.text ?? '';
}

// Je Absatz, Listenpunkt oder Tabellenzelle ein Text, damit nichts zusammenklebt.
function textbloecke(tokens) {
  return tokens.flatMap((t) => {
    if (t.type === 'list') return t.items.flatMap((i) => textbloecke(i.tokens));
    if (t.type === 'blockquote') return textbloecke(t.tokens);
    if (t.type === 'table') return [...t.header, ...t.rows.flat()].map((zelle) => zelle.tokens.map(klartext).join(''));
    return [klartext(t)];
  }).filter((text) => text.trim());
}

// Punkte nach diesen Abkürzungen beenden keinen Satz. Einzelne Buchstaben zählen nur in diesen festen Verbindungen dazu.
const FESTE_ABKUERZUNG = /(?<![\p{L}\p{N}])(?:z\. ?B|d\. ?h|u\. ?a|o\. ?ä|v\. ?a|z\. ?T|u\. ?U|s\. ?o|s\. ?u|i\. ?d\. ?R|bzw|ca|vgl|ggf|sog|inkl|evtl|Nr|Abs|Abschn)\./giu;
const MONAT = 'Januar|Februar|März|April|Mai|Juni|Juli|August|September|Oktober|November|Dezember';
// Ordnungszahl: vor einem Monat oder nach Artikel und Präposition („der 2. Schritt“), nicht aber „Schritt 3. Danach“.
const ORDNUNGSZAHL = new RegExp(`(?<!\\p{L})(?:(?:der|die|das|den|dem|des|am|im|zum|zur|vom|beim|ab|bis|ein|eine|einem|einen|jeder|jedes|jede)\\s+\\d{1,2}|\\d{1,2}(?=\\.\\s+(?:${MONAT})(?!\\p{L})))\\.`, 'giu');

export function zaehleSaetze(text) {
  const ohnePunkte = (treffer) => treffer.replaceAll('.', '');
  const bereinigt = text.replace(FESTE_ABKUERZUNG, ohnePunkte).replace(ORDNUNGSZAHL, ohnePunkte);
  let anzahl = 0;
  let beginn = 0;
  for (const ende of bereinigt.matchAll(/[.!?…]+["“”»«)\]]*(?=\s|$)/gu)) {
    const nach = ende.index + ende[0].length;
    // Klein geht es im selben Satz weiter, etwa nach „usw.“ oder „etc.“.
    if (/^\s+\p{Ll}/u.test(bereinigt.slice(nach))) continue;
    anzahl += 1;
    beginn = nach;
  }
  // Ein Rest ohne Satzzeichen zählt als Satz.
  return anzahl + (/[\p{L}\p{N}]/u.test(bereinigt.slice(beginn)) ? 1 : 0);
}

const woerter = (bloecke) => bloecke.join(' ').split(/\s+/).filter((w) => /[\p{L}\p{N}]/u.test(w)).length;
export const zaehleWoerter = (markdown) => woerter(textbloecke(lies(markdown)));

const istUeberschrift = (token, tiefe, titel) => token.type === 'heading' && token.depth === tiefe && klartext(token).trim() === titel;

// Inhalt unter einer Überschrift bis zur nächsten gleicher oder höherer Ebene; null, wenn sie fehlt.
function abschnitt(tokens, tiefe, titel) {
  const start = tokens.findIndex((t) => istUeberschrift(t, tiefe, titel));
  if (start < 0) return null;
  const danach = tokens.slice(start + 1);
  const ende = danach.findIndex((t) => t.type === 'heading' && t.depth <= tiefe);
  return ende < 0 ? danach : danach.slice(0, ende);
}

// Zeilen der ersten Tabelle mit genau diesen Spalten, als Objekte je Spaltenname.
function tabelle(tokens, spalten) {
  const treffer = tokens.find((t) => t.type === 'table' && t.header.map((z) => klartext(z).trim()).join('|') === spalten.join('|'));
  return treffer?.rows.map((zeile) => Object.fromEntries(spalten.map((s, i) => [s, { text: klartext(zeile[i]).trim(), tokens: zeile[i].tokens }])));
}

const links = (tokens) => tokens.flatMap((t) => (t.type === 'link' ? [t] : links(t.tokens ?? [])));
const tabellenname = (spalten) => `| ${spalten.join(' | ')} |`;

export const pruefeSeitenbestand = (vorhanden) => SEITEN.filter((s) => !vorhanden.includes(s)).map((s) => `${s}: Seite fehlt`);

export function pruefeEli5(markdown, datei, thema) {
  const tokens = lies(markdown).filter((t) => t.type !== 'space');
  const eli5 = `ELI5: ${thema}`;
  const vergleich = `Alltagsvergleich: ${thema}`;
  const erklaerung = abschnitt(tokens, 3, eli5);
  if (!erklaerung) return [`${datei}: Überschrift „### ${eli5}“ fehlt`];
  const fehler = [];
  const saetze = textbloecke(erklaerung).reduce((summe, block) => summe + zaehleSaetze(block), 0);
  if (!saetze) fehler.push(`${datei}: unter „### ${eli5}“ steht kein Text`);
  if (saetze > MAX_SAETZE) fehler.push(`${datei}: „### ${eli5}“ hat ${saetze} Sätze, erlaubt sind höchstens ${MAX_SAETZE}`);
  const start = tokens.findIndex((t) => istUeberschrift(t, 3, eli5));
  const folgende = tokens.slice(start + 1).find((t) => t.type === 'heading');
  if (!folgende || !istUeberschrift(folgende, 3, vergleich)) {
    fehler.push(`${datei}: auf „### ${eli5}“ muss „### ${vergleich}“ folgen`);
  } else if (!textbloecke(abschnitt(tokens, 3, vergleich)).length) {
    fehler.push(`${datei}: unter „### ${vergleich}“ steht kein Text`);
  }
  return fehler;
}

export function pruefeVeralteteVerfahren(markdown, datei = KAPITEL[0]) {
  const spalten = ['Verfahren', 'Status', 'Alternative'];
  const zeilen = tabelle(abschnitt(lies(markdown), 2, 'Veraltete Verfahren') ?? [], spalten);
  if (!zeilen) return [`${datei}: Tabelle ${tabellenname(spalten)} unter „## Veraltete Verfahren“ fehlt`];
  return VERALTETE_VERFAHREN.flatMap((verfahren) => {
    const zeile = zeilen.find((z) => z.Verfahren.text.toLowerCase().includes(verfahren.toLowerCase()));
    if (!zeile) return [`${datei}: ${verfahren} fehlt in der Tabelle der veralteten Verfahren`];
    const fehler = [];
    if (!/(?<!nicht )veraltet/i.test(zeile.Status.text)) fehler.push(`${datei}: ${verfahren}: Status muss „Veraltet“ enthalten`);
    if (!/[\p{L}\p{N}]/u.test(zeile.Alternative.text)) fehler.push(`${datei}: ${verfahren}: Alternative fehlt`);
    return fehler;
  });
}

export function pruefeSupplyChain(markdown, datei = KAPITEL[4]) {
  const titel = 'Supply Chain und Tests';
  const inhalt = abschnitt(lies(markdown), 2, titel);
  if (!inhalt) return [`${datei}: Abschnitt „## ${titel}“ fehlt`];
  const bloecke = textbloecke(inhalt);
  const text = bloecke.join(' ');
  const fehler = [['Supply Chain', /supply[- ]chain/i], ['Tests', /test/i], ['das BFF', /\bBFF|Backend for Frontend/i]]
    .filter(([, muster]) => !muster.test(text))
    .map(([thema]) => `${datei}: „## ${titel}“ nennt ${thema} nicht`);
  const anzahl = woerter(bloecke);
  if (anzahl > MAX_WOERTER) fehler.push(`${datei}: „## ${titel}“ hat ${anzahl} Wörter, erlaubt sind höchstens ${MAX_WOERTER}`);
  return fehler;
}

const PFAD_SPALTEN = ['Abschnitt', 'Minuten'];
const pfadZeilen = (markdown) => tabelle(lies(markdown), PFAD_SPALTEN);
const minuten = (zeile) => (/^[1-9]\d*$/.test(zeile.Minuten.text) ? Number(zeile.Minuten.text) : 0);

export const summeMinuten = (markdown) => (pfadZeilen(markdown) ?? []).reduce((summe, z) => summe + minuten(z), 0);

export function pruefeVortragspfad(markdown, vorhanden, datei = 'vortragspfad.md') {
  const zeilen = pfadZeilen(markdown);
  if (!zeilen) return [`${datei}: Tabelle ${tabellenname(PFAD_SPALTEN)} fehlt`];
  const fehler = [];
  const ziele = [];
  for (const zeile of zeilen) {
    const { text } = zeile.Abschnitt;
    const link = links(zeile.Abschnitt.tokens)[0];
    const ziel = link?.href.replace(/^\.\//, '').replace(/#.*$/, '');
    if (!link) fehler.push(`${datei}: Abschnitt hat keinen Link auf eine Seite: ${text}`);
    else if (!vorhanden.includes(ziel)) fehler.push(`${datei}: Link auf unbekannte Seite: ${link.href}`);
    else if (!PFAD.includes(ziel)) fehler.push(`${datei}: gehört nicht in den Vortragspfad: ${ziel}`);
    else ziele.push(ziel);
    if (!minuten(zeile)) fehler.push(`${datei}: Minuten müssen eine positive ganze Zahl sein: ${text}`);
  }
  // Reihenfolge und Vollständigkeit erst prüfen, wenn die Zeilen selbst stimmen, sonst folgen Fehler aus Fehlern.
  if (fehler.length) return fehler;
  const falsch = PFAD.filter((seite) => ziele.filter((z) => z === seite).length !== 1);
  if (falsch.length) return falsch.map((seite) => `${datei}: ${seite} muss genau einmal vorkommen`);
  if (ziele.join() !== PFAD.join()) return [`${datei}: Reihenfolge muss Übersicht, dann Kapitel 1 bis 7 sein`];
  return [];
}

// Echtes Kalenderdatum im Format JJJJ-MM-TT; „2026-02-30“ verschiebt sich beim Umrechnen und fällt so auf.
function istDatum(text) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(text)) return false;
  const zeit = new Date(`${text}T00:00:00Z`);
  return !Number.isNaN(zeit.getTime()) && zeit.toISOString().startsWith(text);
}

// Meldung zum Prüfdatum oder null.
function datumsfehler(text, heute) {
  if (!istDatum(text)) return `Datum muss ein echtes Datum im Format JJJJ-MM-TT sein: „${text}“`;
  return text > heute ? `Prüfdatum liegt in der Zukunft: ${text}` : null;
}

function entwurfsfehler(href, status) {
  const adresse = new URL(href);
  // Entwürfe liegen auch auf httpwg.org, rfc-editor.org oder github.io; ihr Name beginnt immer mit „draft-“.
  if (!/\/draft-[a-z0-9]+-/i.test(adresse.pathname)) return null;
  const version = adresse.pathname.match(/draft-[a-z0-9-]*?[-/](\d{2})(?=$|[/.])/i)?.[1];
  const genannt = status.match(/Version\s+(\d+)/)?.[1];
  const passt = genannt !== undefined && (version === undefined || Number(genannt) === Number(version));
  if (status.includes('Entwurf') && passt) return null;
  return `Internet-Draft braucht den Status „Entwurf, Version ${version ? Number(version) : 'NN'}“`;
}

function quellenZeilen(markdown, datei) {
  const zeilen = tabelle(lies(markdown), QUELLEN_SPALTEN);
  if (!zeilen) return { fehler: [`${datei}: Tabelle ${tabellenname(QUELLEN_SPALTEN)} fehlt`] };
  return zeilen.length ? { zeilen } : { fehler: [`${datei}: Tabelle enthält keine Quelle`] };
}

const zeilenname = (zeile) => zeile.Kürzel.text || zeile.Quelle.text;

export function pruefeQuellen(markdown, heute, datei = 'quellen.md') {
  const { zeilen, fehler } = quellenZeilen(markdown, datei);
  if (fehler) return fehler;
  return zeilen.flatMap((zeile) => {
    const meldungen = [];
    const link = links(zeile.Quelle.tokens)[0];
    const titel = link ? klartext(link).trim() : '';
    if (!titel || !/^https:\/\//.test(link.href) || !URL.canParse(link.href)) meldungen.push('Quelle muss ein Link mit Titel auf https sein');
    else meldungen.push(entwurfsfehler(link.href, zeile.Status.text));
    meldungen.push(datumsfehler(zeile['Geprüft am'].text, heute));
    return meldungen.filter(Boolean).map((m) => `${datei}: ${zeilenname(zeile)}: ${m}`);
  });
}

export function pruefeAktualitaet(markdown, heute, datei = 'quellen.md') {
  const { zeilen, fehler } = quellenZeilen(markdown, datei);
  if (fehler) return fehler;
  return zeilen.flatMap((zeile) => {
    const datum = zeile['Geprüft am'].text;
    const tage = (Date.parse(heute) - Date.parse(datum)) / 86_400_000;
    const meldung = datumsfehler(datum, heute)
      ?? (tage > MAX_ALTER_TAGE ? `zuletzt vor ${tage} Tagen geprüft, erlaubt sind höchstens ${MAX_ALTER_TAGE}` : null);
    return meldung ? [`${datei}: ${zeilenname(zeile)}: ${meldung}`] : [];
  });
}

export function pruefeVertiefungen(markdown, datei) {
  const ueberschriften = lies(markdown).filter((t) => t.type === 'heading').map((t) => ({ tiefe: t.depth, text: klartext(t).trim() }));
  const fehler = [];
  const eigeneSeite = datei.startsWith('vertiefung-');
  if (eigeneSeite && !ueberschriften.some((u) => u.tiefe === 1 && u.text.startsWith('Vertiefung: '))) {
    fehler.push(`${datei}: Titel muss mit „Vertiefung:“ beginnen`);
  }
  for (const { tiefe, text } of ueberschriften) {
    if (!/\bVertiefung\b/i.test(text) || (eigeneSeite && tiefe === 1)) continue;
    if (tiefe !== 2 || !/^Vertiefung: \S/.test(text)) fehler.push(`${datei}: Vertiefung nur als „## Vertiefung: …“ kennzeichnen: ${text}`);
  }
  return fehler;
}
