// An own file instead of a script in the page: this way the Content Security Policy needs no 'unsafe-inline' (NFR-015).
document.getElementById('load').addEventListener('click', async () => {
  const output = document.getElementById('output');
  output.textContent = 'Lade ...';
  try {
    // Without the X-CSRF header the BFF rejects. The browser sends cookies to the same origin by itself.
    const response = await fetch('/api/bestellungen', { headers: { 'X-CSRF': '1' } });
    if (response.status === 401) {
      output.textContent = 'Nicht angemeldet oder Sitzung beendet. Bitte anmelden.';
      return;
    }
    if (!response.ok) {
      output.textContent = `Fehler ${response.status}. Bitte erneut versuchen.`;
      return;
    }
    const orders = await response.json();
    // textContent instead of innerHTML: data is never interpreted as HTML.
    output.textContent = orders.map((order) => `${order.nummer}: ${order.menge} x ${order.artikel}`).join('\n');
  } catch {
    output.textContent = 'Keine Verbindung. Bitte erneut versuchen.';
  }
});
