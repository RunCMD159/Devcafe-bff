// The seven demo steps of docs/praesentation/07-live-demo.md, one test each, against the complete system (NFR-008).
// They are one continuous session in one page, as on the stage. Console lines come from the chapter itself.
import { randomBytes } from 'node:crypto';
import { APP, ISSUER, LOGIN, USER, openBrowser } from './browser.mjs';
import { chapterSteps, consoleLines, runInConsole } from './chapter.mjs';
import { expect, test } from './fixtures.mjs';
import {
  SERVICES, backOnStartPage, claim, clientSecret, https, issuedTokens, logOf, onLoginPage, ordersStatusWithSession,
  refreshCount, sessionCookie, submitCredentials,
} from './helpers.mjs';
import { idTokenUses, record, search, unexpectedJwts } from './traffic.mjs';

test.describe.serial('demo steps of the chapter', () => {
  let opened;
  let context;
  let page;
  let traffic;
  const stored = [];
  // Secrets that exist in this session, collected for the search of the logs (NFR-016).
  const seen = { session: [], login: [], code: [] };
  // Token sets that existed before this session belong to other tests and are still searched for.
  let before;

  test.beforeAll(async ({ browserName }) => {
    opened = await openBrowser(browserName);
    context = opened.context;
    traffic = record(context);
    page = await context.newPage();
    before = issuedTokens().length;
  });

  test.afterAll(async () => {
    await opened?.close();
  });

  const tokensOfThisSession = () => issuedTokens().slice(before);
  const tokenSecrets = () => issuedTokens().flatMap(({ access, refresh, id }) => [
    { kind: 'access token', value: access }, { kind: 'refresh token', value: refresh }, { kind: 'ID token', value: id },
  ]);

  /** No access or refresh token in anything the browser has sent or received so far (REQ-029). */
  async function expectNoTokensInTraffic() {
    await traffic.settle();
    const secrets = tokenSecrets();
    expect(secrets.filter((secret) => secret.value).length, 'real token values are known').toBeGreaterThanOrEqual(3);
    expect(search(traffic.entries, secrets)).toEqual([]);
    expect(unexpectedJwts(traffic.entries, LOGIN)).toEqual([]);
    expect(traffic.unreadable).toEqual([]);
  }

  /** What scripts of the page can read, kept for the search. */
  async function snapshot(label) {
    await page.waitForLoadState('load');
    await traffic.settle();
    const values = await page.evaluate(async () => ({
      cookie: document.cookie,
      local: JSON.stringify(Object.entries(localStorage)),
      session: JSON.stringify(Object.entries(sessionStorage)),
      databases: (await indexedDB.databases()).length,
    }));
    expect(values.databases, `${label}: IndexedDB`).toBe(0);
    expect(values.cookie.includes('__Host-session'), `${label}: document.cookie shows the session`).toBe(false);
    for (const key of ['cookie', 'local', 'session']) {
      stored.push({ url: page.url(), place: `${APP}/`, part: `${key} (${label})`, text: values[key] });
    }
  }

  test('Chapter 7: the seven steps and their console lines are the ones the tests expect', () => {
    const steps = chapterSteps();
    expect(steps.map((step) => step.number)).toEqual([1, 2, 3, 4, 5, 6, 7]);
    expect(steps.map((step) => step.blocks.map((block) => block.length))).toEqual([[], [], [3], [1], [], [2], []]);
  });

  test('Step 1 (REQ-025, REQ-026, REQ-029, REQ-044): open the application, sign in, look at the traffic', async () => {
    await page.goto(`${APP}/`);
    const signInLink = page.getByRole('link', { name: 'Anmelden' });
    await expect(signInLink).toBeVisible();
    await expect(page.getByRole('button')).toHaveCount(0);
    await page.waitForLoadState('networkidle');
    expect(traffic.entries.some((entry) => entry.url.startsWith(`${LOGIN}/`)), 'no automatic login').toBe(false);
    await snapshot('signed out');

    const loginResponse = page.waitForResponse(`${APP}/bff/login`);
    await signInLink.click();
    const login = await loginResponse;
    expect(login.status()).toBe(302);
    expect((await login.headerValue('location')).startsWith(`${ISSUER}/protocol/openid-connect/auth?`)).toBe(true);
    await page.waitForURL(onLoginPage);
    await snapshot('login page');

    const pending = (await context.cookies(APP)).find((cookie) => cookie.name === '__Host-login');
    expect(Boolean(pending), 'the browser stored __Host-login').toBe(true);
    expect({ sameSite: pending.sameSite, secure: pending.secure, httpOnly: pending.httpOnly, path: pending.path, domain: pending.domain })
      .toEqual({ sameSite: 'Strict', secure: true, httpOnly: true, path: '/', domain: 'app.example.com' });
    seen.login.push(pending.value);

    const callbackRequest = page.waitForRequest((request) => request.url().startsWith(`${APP}/bff/callback?`));
    await submitCredentials(page);
    const callback = await callbackRequest;
    const sent = (await callback.allHeaders()).cookie ?? '';
    // The headers the browser really put on the wire, reduced to yes or no.
    expect(/(^|;\s*)__Host-login=/.test(sent), 'the callback request carries __Host-login').toBe(true);
    const response = await callback.response();
    expect(response.status()).toBe(303);
    expect((await response.allHeaders()).location).toBe('/');
    const cookies = (await response.headersArray()).filter((header) => header.name.toLowerCase() === 'set-cookie');
    expect(cookies.some((header) => header.value.startsWith('__Host-session=')), 'callback sets __Host-session').toBe(true);
    // Reached by the redirect after the form of Keycloak, not by a navigation of the test.
    expect(Boolean(callback.redirectedFrom()?.url().startsWith(`${ISSUER}/login-actions/authenticate?`))).toBe(true);
    seen.code.push(new URL(callback.url()).searchParams.get('code'));

    await page.waitForURL(`${APP}/`);
    await expect(page.getByRole('button', { name: 'Abmelden' })).toBeVisible();
    expect(Boolean(await sessionCookie(context)), 'session cookie set').toBe(true);
    expect((await context.cookies(APP)).some((cookie) => cookie.name === '__Host-login')).toBe(false);
    seen.session.push((await sessionCookie(context)).value);
    await snapshot('signed in');
    expect(tokensOfThisSession().length, 'the BFF redeemed the code').toBe(1);
    await expectNoTokensInTraffic();
  });

  test('Step 2 (REQ-028, REQ-029): the session cookie', async () => {
    const cookie = await sessionCookie(context);
    expect({ httpOnly: cookie.httpOnly, secure: cookie.secure, sameSite: cookie.sameSite, path: cookie.path })
      .toEqual({ httpOnly: true, secure: true, sameSite: 'Strict', path: '/' });
    // A random session id, no token.
    expect(/^[A-Za-z0-9_-]{32,}$/.test(cookie.value), 'opaque random value').toBe(true);
    expect(tokenSecrets().some((secret) => secret.value?.includes(cookie.value)), 'part of a token').toBe(false);
    expect(search([{ url: APP, place: `${APP}/`, part: 'session cookie', text: cookie.value }], tokenSecrets())).toEqual([]);
  });

  test('Step 3 (REQ-029): no token for JavaScript', async () => {
    const [cookieLine, storageLine, databaseLine] = consoleLines(3);
    const visible = await runInConsole(page, [cookieLine]);
    expect(visible.includes('__Host-session'), 'document.cookie shows the session').toBe(false);
    expect(Boolean(await sessionCookie(context)), 'although the developer tools show it').toBe(true);
    expect(await runInConsole(page, [storageLine])).toBe('{"local":{},"session":{}}');
    expect(await runInConsole(page, [databaseLine])).toEqual([]);
    await expectNoTokensInTraffic();
  });

  test('Step 4 (REQ-032, REQ-033, REQ-034, REQ-044): API call of the application and without the CSRF header', async () => {
    const apiRequest = page.waitForRequest(`${APP}/api/bestellungen`);
    await page.getByRole('button', { name: 'Bestellungen laden' }).click();
    const request = await apiRequest;
    const headers = await request.allHeaders();
    expect(headers['x-csrf']).toBe('1');
    expect(/(^|;\s*)__Host-session=/.test(headers.cookie ?? ''), 'the request carries the cookie').toBe(true);
    expect(headers.authorization, 'no token from the browser').toBeUndefined();
    expect((await request.response()).status()).toBe(200);
    await expect(page.getByRole('status')).toHaveText('Bestellungen geladen.');
    await expect(page.getByRole('listitem').first()).toContainText('B-1001');

    expect(await runInConsole(page, consoleLines(4))).toBe(403);
    await expectNoTokensInTraffic();
  });

  test('Step 5 (REQ-038, NFR-016): the BFF refreshes the expired access token', async () => {
    const issued = issuedTokens();
    const expiry = claim(issued.at(-1).access, 'exp') * 1000;
    // Real expiry of the real token, lifetime set by the gate (DEMO_ACCESS_TOKEN_SECONDS).
    await page.waitForTimeout(Math.max(0, expiry + 1_000 - Date.now()));

    const logged = refreshCount();
    const requests = [];
    const note = (request) => requests.push(`${request.method()} ${new URL(request.url()).origin}${new URL(request.url()).pathname}`);
    context.on('request', note);
    const answered = page.waitForResponse(`${APP}/api/bestellungen`);
    await page.getByRole('button', { name: 'Bestellungen laden' }).click();
    expect((await answered).status()).toBe(200);
    await expect(page.getByRole('status')).toHaveText('Bestellungen geladen.');
    await page.waitForLoadState('networkidle');
    context.off('request', note);

    // Only the API call, nothing to the identity server.
    expect(requests).toEqual([`GET ${APP}/api/bestellungen`]);
    expect(refreshCount()).toBe(logged + 1);
    const renewed = issuedTokens();
    expect(renewed.length).toBe(issued.length + 1);
    expect(renewed.at(-1).access !== issued.at(-1).access, 'a new access token').toBe(true);

    const lines = logOf('bff').split('\n').filter((line) => line.includes('Access token refreshed.'));
    const entries = lines.map((line) => ({ url: APP, place: 'log of bff', part: 'refresh entry', text: line }));
    const secrets = [...tokenSecrets(), ...seen.session.map((value) => ({ kind: 'session id', value }))];
    // A log must not even name the ID token: it is tolerated in the traffic of the logout only.
    expect(search(entries, secrets)).toEqual([]);
    await expectNoTokensInTraffic();
  });

  test('Step 6 (REQ-029): the remaining risk, script of the page calls the API with the header', async () => {
    const apiRequest = page.waitForRequest(`${APP}/api/bestellungen`);
    const [status, body] = await runInConsole(page, consoleLines(6));
    expect((await apiRequest).headers().authorization, 'no token needed').toBeUndefined();
    expect(status).toBe(200);
    expect(body).toContain('B-1001');
    await expectNoTokensInTraffic();
  });

  test('Step 7 (REQ-042, REQ-044): sign out, then the call of step 6 again', async () => {
    const old = (await sessionCookie(context)).value;
    const logoutResponse = page.waitForResponse(`${APP}/bff/logout`);
    const kept = await traffic.keepBody(page, 'POST', `${APP}/bff/logout`);
    await backOnStartPage(page, `${ISSUER}/protocol/openid-connect/logout?`,
      () => page.getByRole('button', { name: 'Abmelden' }).click());
    const logout = await logoutResponse;
    await kept();
    expect(logout.request().method()).toBe('POST');
    expect(logout.status()).toBe(200);
    const cleared = (await logout.headersArray()).filter((header) => header.name.toLowerCase() === 'set-cookie');
    expect(cleared.some((header) => /^__Host-session=;.*Max-Age=0/i.test(header.value)), 'logout deletes the cookie').toBe(true);
    expect(Boolean(await sessionCookie(context)), 'session cookie deleted').toBe(false);
    await expect(page.getByRole('link', { name: 'Anmelden' })).toBeVisible();
    await page.waitForLoadState('networkidle');
    await snapshot('signed out again');

    const [status] = await runInConsole(page, consoleLines(6));
    expect(status).toBe(401);
    // Ended in the BFF and at the identity server, not only in this browser.
    expect(await ordersStatusWithSession(old)).toBe(401);
    const refused = await https(`${ISSUER}/protocol/openid-connect/token`, { method: 'POST', form: {
      client_id: 'bestell-bff', client_secret: clientSecret(), grant_type: 'refresh_token',
      refresh_token: tokensOfThisSession().at(-1).refresh,
    } });
    expect(refused.status).toBe(400);
    expect(JSON.parse(refused.text).error).toBe('invalid_grant');
    await expectNoTokensInTraffic();

    // The next login asks for credentials again.
    await page.getByRole('link', { name: 'Anmelden' }).click();
    await page.waitForURL(onLoginPage);
    await expect(page.locator('#username')).toBeVisible();
    await expect(page.locator('#password')).toBeVisible();
    expect(Boolean(await sessionCookie(context)), 'no session without credentials').toBe(false);
    await expectNoTokensInTraffic();
  });

  const logEntries = () => SERVICES.flatMap((service) => logOf(service).split('\n')
    .map((text) => ({ url: APP, place: `log of ${service}`, part: 'line', text })));

  test('REQ-029 NFR-016: the real token values are nowhere in requests, responses, storage or logs', async () => {
    await traffic.settle();
    const own = tokensOfThisSession();
    // Positive control: one login and at least one refresh of this session have been recorded.
    expect(own.length).toBeGreaterThanOrEqual(2);
    for (const set of own) expect([claim(set.access, 'typ'), claim(set.refresh, 'typ'), claim(set.id, 'typ')]).toEqual(['Bearer', 'Refresh', 'ID']);

    const tokens = tokenSecrets();
    const browser = [...traffic.entries, ...stored];
    expect(search(browser, tokens)).toEqual([]);
    expect(unexpectedJwts(browser, LOGIN)).toEqual([]);
    expect(traffic.unreadable).toEqual([]);
    // The ID token of the login passes once: in the answer of the BFF and in the navigation to Keycloak.
    expect(idTokenUses(traffic.entries, own[0].id)).toEqual([1, 1]);
    for (const set of own.slice(1)) expect(idTokenUses(traffic.entries, set.id)).toEqual([0, 0]);

    const logs = logEntries();
    const secrets = [
      // No place of the traffic is tolerated here: a log must not contain any token, not even the ID token.
      ...tokens,
      ...seen.session.map((value) => ({ kind: 'session id', value })),
      ...seen.login.map((value) => ({ kind: 'login cookie', value })),
      ...seen.code.map((value) => ({ kind: 'authorization code', value })),
      { kind: 'password', value: USER.password },
      { kind: 'client secret', value: clientSecret().trim() },
    ];
    expect(search(logs, secrets)).toEqual([]);
    expect(search(browser, [{ kind: 'client secret', value: clientSecret().trim() }])).toEqual([]);

    test.info().annotations.push({ type: 'searched', description:
      `${browser.length} request, response and storage parts and ${logs.length} log lines of ${SERVICES.length} services for `
      + `${tokens.length} token values of ${tokens.length / 3} token responses, ${secrets.length - tokens.length} other secrets` });
  });

  test('REQ-029 NFR-016: counter test, the search does find planted values', async () => {
    const real = tokensOfThisSession().at(-1).access;
    const secrets = [{ kind: 'access token', value: real }];
    // Real value where scripts could keep it. It stays inside the browser, nothing is sent.
    await page.goto(`${APP}/`);
    await page.evaluate((value) => localStorage.setItem('planted', value), real);
    const local = await page.evaluate(() => JSON.stringify(Object.entries(localStorage)));
    await page.evaluate(() => localStorage.clear());
    expect(search([{ url: APP, place: `${APP}/`, part: 'local storage', text: local }], secrets))
      .toEqual([`access token in local storage of ${APP}/`]);
    // Real value cut to its signature, URL encoded, and in a place name: found, and never repeated in the report.
    const hits = search([
      { url: APP, place: `${APP}/x`, part: 'request body', text: `a=${encodeURIComponent(real.split('.')[2])}` },
      { url: APP, place: `${APP}/${real}`, part: 'request URL', text: real },
    ], secrets);
    expect(hits).toEqual([`access token in request body of ${APP}/x`, `access token in request URL of ${APP}/***`]);
    expect(hits.join().includes(real), 'the report repeats the value').toBe(false);

    // A random value through the network: every recorded part is really searched. The answers come from the test.
    const canary = `planted${randomBytes(24).toString('hex')}`;
    const probe = await context.newPage();
    await probe.route(`${APP}/planted**`, (route) => route.fulfill({ status: 200, headers: { 'x-planted': canary }, body: canary }));
    await probe.goto(`${APP}/planted?value=${canary}`);
    await probe.evaluate((value) => fetch('/planted', { method: 'POST', headers: { 'x-planted': value }, body: value })
      .then((response) => response.text()), canary);
    await probe.close();
    await traffic.settle();
    const parts = new Set(search(traffic.entries, [{ kind: 'canary', value: canary }])
      .map((hit) => hit.replace(/^canary in (.*) of .*$/, '$1')));
    expect([...parts].sort()).toEqual([
      'GET response body', 'POST response body', 'request URL', 'request body', 'request headers', 'response headers',
    ]);

    // The logs are really read: a line that the BFF has written is found by the same search.
    expect(search(logEntries(), [{ kind: 'known line', value: 'Access token refreshed.' }]))
      .toEqual(['known line in line of log of bff']);
  });
});
