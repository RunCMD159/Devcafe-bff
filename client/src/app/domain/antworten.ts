/** Prüft die Antworten des BFF, statt ihrer Form zu vertrauen. */

export interface Bestellung {
  readonly nummer: string;
  readonly artikel: string;
  readonly menge: number;
}

function feld(wert: unknown, name: string): unknown {
  return typeof wert === 'object' && wert !== null ? (wert as Record<string, unknown>)[name] : undefined;
}

function text(wert: unknown, name: string): string {
  const inhalt = feld(wert, name);
  if (typeof inhalt !== 'string' || inhalt === '') {
    throw new Error(`Antwort ohne „${name}“`);
  }
  return inhalt;
}

/** Einzige Stelle, die den Feldnamen der Antwort von GET /bff/user kennt. */
export function leseAnzeigename(antwort: unknown): string {
  return text(antwort, 'anzeigename');
}

export function leseBestellungen(antwort: unknown): Bestellung[] {
  if (!Array.isArray(antwort)) {
    throw new Error('Bestellungen sind keine Liste');
  }
  return antwort.map((eintrag: unknown) => {
    const menge = feld(eintrag, 'menge');
    if (typeof menge !== 'number') {
      throw new Error('Antwort ohne „menge“');
    }
    return { nummer: text(eintrag, 'nummer'), artikel: text(eintrag, 'artikel'), menge };
  });
}

/**
 * Sicherheit: Der Browser navigiert nur zu absoluten https-Adressen ohne Zugangsdaten. „javascript:“ und
 * „data:“ würden Code ausführen, http gäbe das ID Token in der Adresse unverschlüsselt preis. Den Host
 * prüft der Client nicht: Er kennt den Identity Server nicht, und die Adresse kommt vom eigenen BFF.
 */
export function leseLogoutAdresse(antwort: unknown): string {
  const adresse = new URL(text(antwort, 'logoutUrl'));
  if (adresse.protocol !== 'https:' || adresse.username !== '' || adresse.password !== '') {
    throw new Error('Unzulässige Logout-Adresse');
  }
  return adresse.href;
}
