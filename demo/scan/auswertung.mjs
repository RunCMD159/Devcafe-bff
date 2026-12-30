// Bewertung der Scan-Ergebnisse (NFR-012, NFR-017). Reine Funktionen, ohne Netzwerk und Docker.
import { stand, vergleicheRpm } from './rpm.mjs';

const SCHWELLE = 7.0;
const HOCH = new Set(['HIGH', 'CRITICAL']);
const FELDER = ['id', 'paket', 'grund', 'ablauf'];

function istDatum(text) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(text)) return false;
  const datum = new Date(`${text}T00:00:00Z`);
  return !Number.isNaN(datum.getTime()) && datum.toISOString().startsWith(text);
}

// Eintrag in ausnahmen.json: { "id": "CVE-…", "paket": "gruppe:artefakt", "grund": "…", "ablauf": "JJJJ-MM-TT" }
// Eine Ausnahme gilt bis einschließlich Ablaufdatum. Fehlerhafte Einträge gelten nicht und lassen das Gate scheitern.
export function pruefeAusnahmen(text, heute) {
  let liste;
  try {
    liste = JSON.parse(text);
  } catch {
    return { ausnahmen: [], fehler: ['Ausnahmedatei ist kein gültiges JSON.'] };
  }
  if (!Array.isArray(liste)) return { ausnahmen: [], fehler: ['Ausnahmedatei muss eine Liste sein.'] };
  const ausnahmen = [];
  const fehler = [];
  liste.forEach((e, i) => {
    const name = `Ausnahme ${i + 1}${typeof e?.id === 'string' ? ` (${e.id})` : ''}`;
    if (typeof e !== 'object' || e === null || Array.isArray(e)) {
      fehler.push(`${name}: kein Objekt.`);
      return;
    }
    const leer = FELDER.filter((f) => typeof e[f] !== 'string' || e[f].trim() === '');
    const fremd = Object.keys(e).filter((f) => !FELDER.includes(f));
    if (leer.length) fehler.push(`${name}: unvollständig, es fehlt ${leer.join(', ')}.`);
    else if (fremd.length) fehler.push(`${name}: unbekanntes Feld ${fremd.join(', ')}.`);
    else if (!istDatum(e.ablauf)) fehler.push(`${name}: ablauf ist kein Datum JJJJ-MM-TT.`);
    else if (e.ablauf < heute) fehler.push(`${name}: am ${e.ablauf} abgelaufen.`);
    else ausnahmen.push(e);
  });
  return { ausnahmen, fehler };
}

const istRedHat = (oekosystem) => /^Red Hat(:|$)/.test(oekosystem ?? '');

// Einträge der Schwachstelle zum Paket. Red Hat nennt am Eintrag den Stand („Red Hat:enterprise_linux:9“),
// am installierten Paket nur „Red Hat“.
function eintraege(schwachstelle, paket) {
  return (schwachstelle.affected ?? []).filter((a) => a.package?.name === paket.name
    && (istRedHat(paket.ecosystem) ? istRedHat(a.package.ecosystem) : a.package.ecosystem === paket.ecosystem));
}

// Fix-Versionen eines Eintrags; null steht für „ohne Fix“.
function fixe(eintrag) {
  const versionen = (eintrag.ranges ?? []).filter((r) => r.type !== 'GIT')
    .flatMap((r) => r.events ?? []).flatMap((e) => (e.fixed ? [e.fixed] : []));
  return versionen.length ? versionen : [null];
}

// Der Scanner ordnet EL9-Paketen auch Meldungen für el8, el10 und hum1 zu. Nur dann nicht blockieren,
// wenn alles eindeutig ist und kein neuerer Fix für die installierte EL-Version existiert.
function nurAndererStand(paket, schwachstellen) {
  const installiert = stand(paket.version);
  if (!istRedHat(paket.ecosystem) || !installiert || schwachstellen.length === 0) return false;
  return schwachstellen.every((v) => {
    const versionen = eintraege(v, paket).flatMap(fixe);
    return versionen.length > 0 && versionen.every((fix) => {
      if (fix === null || !stand(fix)) return false;
      const vergleich = vergleicheRpm(fix, paket.version);
      return vergleich !== null && (stand(fix) !== installiert || vergleich <= 0);
    });
  });
}

// Ein Befund je Herkunft, Paket, Version und Schwachstelle.
export function befunde(bericht, herkunft) {
  const gefunden = new Map();
  for (const ergebnis of bericht.results ?? []) {
    const quelle = herkunft ?? ergebnis.source.path;
    for (const { package: paket, groups = [], vulnerabilities = [] } of ergebnis.packages ?? []) {
      const gruppen = groups.map((g) => ({ ...g, mitglieder: [] }));
      for (const v of vulnerabilities) {
        let gruppe = gruppen.find((g) => g.ids?.includes(v.id) || g.aliases?.includes(v.id));
        if (!gruppe) gruppen.push(gruppe = { ids: [v.id], mitglieder: [] });
        gruppe.mitglieder.push(v);
      }
      for (const g of gruppen) {
        const zahl = Number.parseFloat(g.max_severity);
        const ids = [...new Set([...(g.ids ?? []), ...(g.aliases ?? [])])];
        const befund = {
          quelle,
          paket: paket.name,
          version: paket.version,
          ids,
          auch: [...new Set(g.mitglieder.flatMap((v) => v.upstream ?? []))],
          score: Number.isFinite(zahl) && zahl > 0 ? zahl : null,
          hoch: g.mitglieder.some((v) => HOCH.has(String(v.database_specific?.severity).toUpperCase())),
          behoben: [...new Set(g.mitglieder.flatMap((v) => eintraege(v, paket).flatMap(fixe)).filter(Boolean))],
          andererStand: nurAndererStand(paket, g.mitglieder),
        };
        gefunden.set([quelle, paket.name, paket.version, ...[...ids].sort()].join(' '), befund);
      }
    }
  }
  return [...gefunden.values()];
}

export const deckt = (ausnahme, befund) => ausnahme.paket === befund.paket && befund.ids.includes(ausnahme.id);

// Ein Befund ohne Bewertung blockiert wie ein hoher: er darf nicht stillschweigend durchgehen.
export function bewerte(liste, ausnahmen) {
  const ergebnis = { blockierend: [], ausgenommen: [], andereRedHat: [], niedrig: [] };
  for (const befund of liste) {
    const schwer = befund.score === null || befund.score >= SCHWELLE || befund.hoch;
    if (!schwer) ergebnis.niedrig.push(befund);
    else if (befund.andererStand) ergebnis.andereRedHat.push(befund);
    else if (ausnahmen.some((a) => deckt(a, befund))) ergebnis.ausgenommen.push(befund);
    else ergebnis.blockierend.push(befund);
  }
  return ergebnis;
}

const schluessel = (b) => [b.paket, b.version, ...[...b.ids].sort()].join(' ');

// Blockiert wird nur, was tatsächlich läuft: Funde, die im fertigen Image nicht mehr vorkommen, sind Information.
export function nurImBasisImage(basis, fertig) {
  const laeuft = new Set(fertig.map(schluessel));
  return basis.filter((b) => !laeuft.has(schluessel(b)));
}

// osv-scanner: 0 = keine Funde, 1 = Funde. Alles andere ist ein Fehler, auch bei lesbarer Ausgabe (etwa Netzausfall).
// erwartet: Pfade, die mit mindestens einem Paket vorkommen müssen; null = irgendein Paket genügt (Image).
export function pruefeScannerLauf({ code, stdout, erwartet }) {
  if (code !== 0 && code !== 1) return { fehler: [`osv-scanner ist fehlgeschlagen (Exit-Code ${code}).`] };
  let json;
  try {
    json = JSON.parse(stdout);
  } catch {
    return { fehler: ['osv-scanner lieferte kein lesbares JSON.'] };
  }
  const mitPaketen = (json.results ?? []).filter((r) => r.packages?.length > 0);
  if (mitPaketen.length === 0) return { json, fehler: ['osv-scanner hat keine Pakete gefunden.'] };
  const fehler = (erwartet ?? [])
    .filter((pfad) => !mitPaketen.some((r) => r.source?.path === pfad))
    .map((pfad) => `osv-scanner hat in ${pfad} keine Pakete gefunden.`);
  return { json, fehler };
}

// Gitleaks endet auch dann mit 0, wenn git scheitert und nichts geprüft wurde. Deshalb zählt die Menge.
export function pruefeGitleaks({ code, stdout, stderr, art }) {
  const fehler = [];
  if (code !== 0) {
    let funde = [];
    try {
      funde = JSON.parse(stdout);
    } catch { /* Meldung folgt unten */ }
    // Nur Regel und Fundstelle ausgeben, nie den Wert.
    for (const f of Array.isArray(funde) ? funde : []) {
      const commit = f.Commit ? ` (Commit ${f.Commit.slice(0, 7)})` : '';
      fehler.push(`Geheimnis: ${f.RuleID} in ${String(f.File).replace(/^\/scan\//, '')}:${f.StartLine}${commit}`);
    }
    if (fehler.length === 0) fehler.push(`Gitleaks ist fehlgeschlagen (Exit-Code ${code}).`);
  }
  if (/(^|\s)ERR\s/.test(stderr)) fehler.push('Gitleaks meldet Fehler, der Scan ist unvollständig.');
  const muster = art === 'verlauf' ? /(\d+) commits scanned/ : /scanned ~(\d+) bytes/;
  if (!(Number(muster.exec(stderr)?.[1]) > 0)) {
    fehler.push(`Gitleaks hat nichts geprüft (${art === 'verlauf' ? 'Git-Verlauf' : 'Arbeitsverzeichnis'}).`);
  }
  return { fehler };
}
