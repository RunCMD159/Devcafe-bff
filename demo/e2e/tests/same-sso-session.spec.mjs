// REQ-042: two logins in one Keycloak SSO session. The library does not revoke the replaced refresh token then,
// because it assumes Keycloak would end the whole client session, including the tokens just issued.
import { createHash, randomBytes } from 'node:crypto';
import { APP, ISSUER } from './browser.mjs';
import { expect, test } from './fixtures.mjs';
import {
  awaitRefresh, backOnStartPage, claim, clientSecret, https, onLoginPage, ordersStatus, ordersStatusWithSession, sessionCookie, signIn,
  submitCredentials,
} from './helpers.mjs';

test('REQ-042: the second login in the same SSO session replaces the first, and the new session survives its refresh', async ({ page, context }) => {
  await signIn(page);
  expect(await ordersStatus(page)).toBe(200);
  const first = (await sessionCookie(context)).value;

  const second = await context.newPage();
  await second.goto(`${APP}/`);
  // The client knows that the browser is signed in and offers no login: a second login is only a direct call.
  await expect(second.getByRole('button', { name: 'Abmelden' })).toBeVisible();
  const startPage = await backOnStartPage(second, `${APP}/bff/callback?`, () => second.goto(`${APP}/bff/login`));
  // Keycloak redirected straight to the callback, without a form: it used its SSO session.
  expect(Boolean(startPage.redirectedFrom()?.redirectedFrom()?.url().startsWith(`${ISSUER}/protocol/openid-connect/auth?`)),
    'no form of Keycloak').toBe(true);
  const renewed = (await sessionCookie(context)).value;
  expect(renewed !== first, 'a new session id').toBe(true);
  expect(await ordersStatusWithSession(first)).toBe(401);
  expect(await ordersStatus(second)).toBe(200);

  // Two refreshes: the first proves the new tokens, the second the rotated one.
  await awaitRefresh(second);
  await awaitRefresh(second);
  expect(await ordersStatus(second)).toBe(200);
  expect((await sessionCookie(context)).value === renewed, 'still the same session').toBe(true);
  await second.close();
});

// The browser never sees the tokens of the BFF. To ask Keycloak itself, the test runs the same flow with the same
// client: codes obtained in the browser within one SSO session, redeemed by the test with the client secret of the demo.
const CLIENT = 'bestell-bff';
const REDIRECT = `${APP}/bff/callback`;
const OIDC = `${ISSUER}/protocol/openid-connect`;

async function backChannel(path, form) {
  const { status, text } = await https(`${OIDC}/${path}`,
    { method: 'POST', form: { client_id: CLIENT, client_secret: clientSecret(), ...form } });
  return { status, body: text ? JSON.parse(text) : {} };
}

/** One authorization code flow. The first one of a context shows the form, further ones use the SSO session. */
async function login(page, { withForm }) {
  const verifier = randomBytes(32).toString('base64url');
  const state = randomBytes(16).toString('base64url');
  const query = new URLSearchParams({
    response_type: 'code', client_id: CLIENT, redirect_uri: REDIRECT, scope: 'openid profile basic', state,
    code_challenge: createHash('sha256').update(verifier).digest('base64url'), code_challenge_method: 'S256',
  });
  // The BFF does not know this state and answers 400 without redeeming the code (REQ-027). The request is read and not
  // the address of the page: Firefox does not show a problem+json answer as a page.
  const callback = page.waitForRequest((request) => {
    const url = new URL(request.url());
    return url.origin === APP && url.searchParams.get('state') === state;
  });
  const answered = callback.then((request) => request.response());
  await page.goto(`${OIDC}/auth?${query}`).catch(() => {});
  if (withForm) {
    await page.waitForURL(onLoginPage);
    await submitCredentials(page);
  }
  const code = new URL((await callback).url()).searchParams.get('code');
  expect((await answered).status()).toBe(400);
  const { status, body } = await backChannel('token',
    { grant_type: 'authorization_code', code, redirect_uri: REDIRECT, code_verifier: verifier });
  expect(status).toBe(200);
  return body;
}

const refresh = (token) => backChannel('token', { grant_type: 'refresh_token', refresh_token: token });
const outcome = ({ status, body }) => (status === 200 ? '200' : `${status} ${body.error}`);
const userinfo = async (token) => (await https(`${OIDC}/userinfo`, { headers: { authorization: `Bearer ${token}` } })).status;

async function twoLogins(page) {
  const older = await login(page, { withForm: true });
  const newer = await login(page, { withForm: false });
  expect(claim(older.access_token, 'sid') === claim(newer.access_token, 'sid'), 'same sid').toBe(true);
  expect(older.refresh_token !== newer.refresh_token).toBe(true);
  return { older, newer };
}

const note = (description) => test.info().annotations.push({ type: 'Keycloak', description });

test('REQ-042: control: without a revocation the tokens of the second login can be refreshed repeatedly', async ({ page }) => {
  const { older, newer } = await twoLogins(page);
  // Positive control for the JWT search of REQ-029: these are the token types it must recognise.
  expect([claim(newer.access_token, 'typ'), claim(newer.refresh_token, 'typ'), claim(newer.id_token, 'typ')])
    .toEqual(['Bearer', 'Refresh', 'ID']);
  const once = await refresh(newer.refresh_token);
  expect(outcome(once)).toBe('200');
  expect(outcome(await refresh(once.body.refresh_token))).toBe('200');
  note(`access token of the replaced login after two refreshes of the new one: userinfo ${await userinfo(older.access_token)}`);
});

test('REQ-042: revoking the replaced refresh token would end the tokens of the second login', async ({ page }) => {
  const { older, newer } = await twoLogins(page);
  expect(await userinfo(newer.access_token)).toBe(200);
  // What the library would do if it ignored that both logins have the same sid.
  const revocation = await backChannel('revoke', { token: older.refresh_token, token_type_hint: 'refresh_token' });
  expect(revocation.status).toBe(200);
  const afterwards = await refresh(newer.refresh_token);
  const access = await userinfo(newer.access_token);
  note(`after revoking the older token: refresh of the newer one ${outcome(afterwards)}, userinfo with its access token ${access}`);
  expect(outcome(afterwards)).toBe('400 invalid_grant');
});

// Observation only: the library leaves this token unrevoked. What can somebody still do who holds it?
test('REQ-042: observation: what the unrevoked replaced refresh token can still do', async ({ page }) => {
  const { older, newer } = await twoLogins(page);
  const replaced = await refresh(older.refresh_token);
  note(`refresh with the replaced token: ${outcome(replaced)}`);
  const current = await refresh(newer.refresh_token);
  note(`refresh with the new token after that: ${outcome(current)}`);
  expect([200, 400]).toContain(replaced.status);
  expect([200, 400]).toContain(current.status);

  // Logout of the new session revokes its token: does that also end the replaced one (REQ-042)?
  await backChannel('revoke', { token: current.body.refresh_token, token_type_hint: 'refresh_token' });
  const afterLogout = await refresh(replaced.body.refresh_token);
  note(`replaced token after the new one has been revoked: ${outcome(afterLogout)}`);
  expect(outcome(afterLogout)).toBe('400 invalid_grant');

  // The other order: the new session has already refreshed once when the replaced token appears.
  await page.context().clearCookies();
  const again = await twoLogins(page);
  const renewed = await refresh(again.newer.refresh_token);
  expect(outcome(renewed)).toBe('200');
  note(`new token refreshed first, then the replaced token: ${outcome(await refresh(again.older.refresh_token))}`);
  note(`new session afterwards: ${outcome(await refresh(renewed.body.refresh_token))}`);
});
