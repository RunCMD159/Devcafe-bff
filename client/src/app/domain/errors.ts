/** Warum ein Aufruf gescheitert ist, soweit der Client dem Benutzer etwas anderes dazu sagt. */
export type Ursache = 'abgemeldet' | 'nicht-erreichbar' | 'keine-verbindung' | 'sonstiges';

/** Status 0: keine Antwort erhalten. Ohne Status: unbrauchbare Antwort oder Fehler im Client. */
export function ursache(status: number | undefined): Ursache {
  switch (status) {
    case 401:
      return 'abgemeldet';
    case 502:
    case 503:
    case 504:
      return 'nicht-erreichbar';
    case 0:
      return 'keine-verbindung';
    default:
      return 'sonstiges';
  }
}
