// Eigene Datei statt Skript in der Seite: So bleibt die Content Security Policy ohne 'unsafe-inline' (NFR-015).
document.getElementById('laden').addEventListener('click', async () => {
  const ausgabe = document.getElementById('ausgabe');
  ausgabe.textContent = 'Lade ...';
  try {
    // Ohne den Header X-CSRF lehnt das BFF ab. Cookies schickt der Browser an dieselbe Origin selbst mit.
    const antwort = await fetch('/api/bestellungen', { headers: { 'X-CSRF': '1' } });
    if (antwort.status === 401) {
      ausgabe.textContent = 'Nicht angemeldet oder Sitzung beendet. Bitte anmelden.';
      return;
    }
    if (!antwort.ok) {
      ausgabe.textContent = `Fehler ${antwort.status}. Bitte erneut versuchen.`;
      return;
    }
    const bestellungen = await antwort.json();
    // textContent statt innerHTML: Daten werden nie als HTML gedeutet.
    ausgabe.textContent = bestellungen.map((b) => `${b.nummer}: ${b.menge} x ${b.artikel}`).join('\n');
  } catch {
    ausgabe.textContent = 'Keine Verbindung. Bitte erneut versuchen.';
  }
});
