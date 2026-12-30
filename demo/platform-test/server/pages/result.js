// Checks in the browser and reports the result to the script via the test server log.
(async () => {
  const yesNo = (value) => (value ? 'ja' : 'nein');
  const response = await fetch('/api/check').catch(() => null);
  const result = {
    login: yesNo(new URLSearchParams(location.search).get('login') === 'ja'),
    session: yesNo(response?.status === 204),
    js: yesNo(!document.cookie.includes('__Host-')), // HttpOnly: scripts must not see the cookie
    secure: yesNo(window.isSecureContext),
  };
  const labels = {
    login: 'Strict-Cookie kommt nach der Anmeldung zurück',
    session: 'Session-Cookie wird mitgesendet',
    js: 'Cookies sind für JavaScript unsichtbar',
    secure: 'Sicherer Kontext (HTTPS)',
  };
  document.getElementById('list').replaceChildren(...Object.entries(result).map(([k, v]) => {
    const li = document.createElement('li');
    li.textContent = `${v === 'ja' ? 'Erfolg' : 'Fehlschlag'}: ${labels[k]}`;
    return li;
  }));
  await fetch('/report?' + new URLSearchParams(result));
  document.getElementById('end').textContent = 'Übertragen. Weiter geht es im Skript.';
})();
