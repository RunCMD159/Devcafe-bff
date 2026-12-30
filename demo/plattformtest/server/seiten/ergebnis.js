// Prüft im Browser und meldet das Ergebnis über das Log des Testservers an das Skript.
(async () => {
  const ja = (wert) => (wert ? 'ja' : 'nein');
  const antwort = await fetch('/api/pruefen').catch(() => null);
  const ergebnis = {
    login: ja(new URLSearchParams(location.search).get('login') === 'ja'),
    session: ja(antwort?.status === 204),
    js: ja(!document.cookie.includes('__Host-')), // HttpOnly: Skripte dürfen das Cookie nicht sehen
    sicher: ja(window.isSecureContext),
  };
  const texte = {
    login: 'Strict-Cookie kommt nach der Anmeldung zurück',
    session: 'Session-Cookie wird mitgesendet',
    js: 'Cookies sind für JavaScript unsichtbar',
    sicher: 'Sicherer Kontext (HTTPS)',
  };
  document.getElementById('liste').replaceChildren(...Object.entries(ergebnis).map(([k, v]) => {
    const li = document.createElement('li');
    li.textContent = `${v === 'ja' ? 'Erfolg' : 'Fehlschlag'}: ${texte[k]}`;
    return li;
  }));
  await fetch('/melden?' + new URLSearchParams(ergebnis));
  document.getElementById('ende').textContent = 'Übertragen. Weiter geht es im Skript.';
})();
