import { expect, test } from '@playwright/test';
import { APP, ISSUER, LOGIN } from './browser.mjs';
import { awaitRefresh, followLogoutUrl, onLoginPage, ordersStatus, sessionCookie, submitCredentials } from './helpers.mjs';

// JWS (three parts) and JWE (five parts). Keycloak issues access, refresh and ID tokens as JWS; that the search
// recognises them is proven in same-sso-session.spec.mjs.
const JWT = /eyJ[A-Za-z0-9_-]+(?:\.[A-Za-z0-9_-]*){2,4}/g;

function kindOf(jwt) {
  const [header, payload] = jwt.split('.');
  try {
    if (JSON.parse(Buffer.from(header, 'base64url')).enc) return 'encrypted';
    return JSON.parse(Buffer.from(payload, 'base64url')).typ ?? 'without typ';
  } catch {
    return 'unreadable';
  }
}

/** Records everything the browser sends and receives. Only places are ever reported, never content. */
function record(context) {
  const entries = [];
  const pending = [];
  const unreadable = [];
  const place = (url) => {
    const { origin, pathname } = new URL(url);
    return `${origin}${pathname.replace(/\/resources\/[^/]+\//, '/resources/*/')}`;
  };
  const add = (url, part, text) => entries.push({ url, place: place(url), part, text: text ?? '' });
  context.on('request', (request) => {
    const url = request.url();
    add(url, 'request URL', url);
    add(url, 'request body', request.postData());
    pending.push(request.allHeaders().then((headers) => add(url, 'request headers', JSON.stringify(headers))));
  });
  context.on('response', (response) => {
    const url = response.url();
    const method = response.request().method();
    pending.push(response.headersArray().then((headers) => add(url, 'response headers', JSON.stringify(headers))));
    // Chrome keeps no body of a redirect.
    if (response.status() < 300 || response.status() >= 400) {
      const failed = `${method} ${place(url)} ${response.status()}`;
      // Chrome never delivers some bodies; a read must not hang the test, and it must not go unnoticed.
      let timer;
      const limit = new Promise((_, reject) => { timer = setTimeout(reject, 5_000); });
      pending.push(Promise.race([response.text(), limit])
        .then((text) => add(url, `${method} response body`, text), () => unreadable.push(failed))
        .finally(() => clearTimeout(timer)));
    }
  });
  return { entries, unreadable, settle: () => Promise.all(pending) };
}

const storage = (page) => page.evaluate(async () => ({
  cookie: document.cookie,
  local: JSON.stringify(Object.entries(localStorage)),
  session: JSON.stringify(Object.entries(sessionStorage)),
  databases: (await indexedDB.databases()).length,
  url: location.href,
}));

test('REQ-029: no access or refresh token reaches the browser and __Host-session is unreadable by script', async ({ page, context }) => {
  const traffic = record(context);
  const stored = [];
  const snapshot = async (label) => {
    await page.waitForLoadState('load');
    await traffic.settle();
    stored.push({ label, ...(await storage(page)) });
  };

  await page.goto(`${APP}/`);
  await page.getByRole('link', { name: 'Anmelden' }).click();
  await page.waitForURL(onLoginPage);
  await snapshot('login page');
  await submitCredentials(page);
  await page.waitForURL(`${APP}/`);
  await snapshot('after login');

  await page.getByRole('button', { name: 'Bestellungen laden' }).click();
  await expect(page.getByRole('status')).toHaveText('Bestellungen geladen.');
  await expect(page.getByRole('listitem').first()).toContainText('B-1001');
  await awaitRefresh(page);
  expect(await ordersStatus(page)).toBe(200);
  await snapshot('after refresh');

  const cookie = await sessionCookie(context);
  expect(cookie.httpOnly).toBe(true);
  expect(cookie.sameSite).toBe('Strict');
  expect(cookie.value.includes('eyJ'), 'the session cookie is no token').toBe(false);
  for (const values of stored) {
    expect(values.cookie.includes('__Host-session'), `${values.label}: document.cookie shows the session`).toBe(false);
    expect(values.databases, `${values.label}: IndexedDB`).toBe(0);
  }

  const logoutUrl = await page.evaluate(async () => (await (await fetch('/bff/logout',
    { method: 'POST', headers: { 'X-CSRF': '1' } })).json()).logoutUrl);
  await traffic.settle();
  await followLogoutUrl(page, logoutUrl);
  await snapshot('after logout');

  const violations = new Set();
  const found = new Set();
  const inspect = (text, where, url, part) => {
    let decoded = text;
    try { decoded = decodeURIComponent(text); } catch { /* not URL encoded */ }
    for (const jwt of new Set([...(text.match(JWT) ?? []), ...(decoded.match(JWT) ?? [])])) {
      const kind = kindOf(jwt);
      found.add(`${kind} in ${part} of ${where}`);
      // The ID token is expected in logoutUrl: in the answer of the BFF and in the navigation to Keycloak.
      const expected = kind === 'ID' && ((part === 'POST response body' && where === `${APP}/bff/logout`)
        || (part === 'request URL' && where === `${ISSUER}/protocol/openid-connect/logout`));
      // Keycloak keeps own state in cookies and form addresses on its origin; those are not tokens of the application.
      const keycloakOwn = !['Bearer', 'Refresh', 'Offline', 'ID'].includes(kind) && url.startsWith(`${LOGIN}/`);
      if (!expected && !keycloakOwn) violations.add(`${kind} in ${part} of ${where}`);
    }
  };
  for (const entry of traffic.entries) inspect(entry.text, entry.place, entry.url, entry.part);
  for (const values of stored) {
    const url = new URL(values.url);
    for (const key of ['cookie', 'local', 'session', 'url']) {
      inspect(values[key], `${url.origin}${url.pathname}`, values.url, `${key} (${values.label})`);
    }
  }

  test.info().annotations.push(
    { type: 'searched', description: `${traffic.entries.length} request and response parts, ${stored.length} storage snapshots` },
    { type: 'token-like values found', description: [...found].join('; ') },
    { type: 'unreadable bodies', description: traffic.unreadable.join('; ') || 'none' },
  );
  // Positive control: the recording sees the one token that is meant to reach the browser.
  expect([...found]).toContain(`ID in POST response body of ${APP}/bff/logout`);
  expect([...violations]).toEqual([]);
  expect(traffic.unreadable).toEqual([]);
});
