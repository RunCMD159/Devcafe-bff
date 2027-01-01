/**
 * Nur relative Pfade zum BFF bekommen den CSRF-Header (REQ-034). Sicherheit: Geprüft wird der Anfang mit
 * genau diesen Präfixen. Absolute Adressen, „//fremd“ und „/\fremd“ (der Browser liest das wie „//fremd“)
 * beginnen nie so und können den Header nicht an eine fremde Origin tragen.
 */
const EIGENE_PRAEFIXE = ['/bff/', '/api/'];

export function istEigenerPfad(url: string): boolean {
  return EIGENE_PRAEFIXE.some((praefix) => url.startsWith(praefix));
}
