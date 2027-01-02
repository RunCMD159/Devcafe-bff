// Shared steps. Nothing here prints tokens, codes, cookies or passwords, and assertions compare secrets only as
// booleans so that a failure cannot show them.
import { expect } from '@playwright/test';
import { execFileSync, spawnSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { request } from 'node:https';
import { join } from 'node:path';
import { APP, ISSUER, LOGIN, USER } from './browser.mjs';

const material = (file) => readFileSync(join(process.env.E2E_MATERIAL, file), 'utf8');

export const onLoginPage = (url) => url.origin === LOGIN;

export async function submitCredentials(page) {
  await page.locator('#username').fill(USER.name);
  await page.locator('#password').fill(USER.password);
  await page.locator('#kc-login').click();
}

/** Login as a user does it: client, link "Anmelden", form of Keycloak, back on the start page. */
export async function signIn(page) {
  await page.goto(`${APP}/`);
  await page.getByRole('link', { name: 'Anmelden' }).click();
  await page.waitForURL(onLoginPage);
  await submitCredentials(page);
  await page.waitForURL(`${APP}/`);
}

/**
 * Runs a navigation and waits until the start page has been loaded anew at the end of redirects from `via`. Waiting for
 * the address alone is not enough when the page already shows it. Returns the request of the start page.
 */
export async function backOnStartPage(page, via, navigate) {
  const arrived = page.waitForResponse((response) => response.url() === `${APP}/`
    && Boolean(response.request().redirectedFrom()?.url().startsWith(via)));
  const loaded = page.waitForEvent('load');
  await navigate();
  const response = await arrived;
  await loaded;
  return response.request();
}

/** Opens logoutUrl from the page of the application, as the client will do it. Keycloak must not ask back. */
export const followLogoutUrl = (page, logoutUrl) => backOnStartPage(page, `${ISSUER}/protocol/openid-connect/logout?`,
  () => page.evaluate((url) => location.assign(url), logoutUrl));

/** API call from the page of the application, as its script makes it. */
export const ordersStatus = (page) => page.evaluate(async () => {
  const response = await fetch('/api/bestellungen', { headers: { 'X-CSRF': '1' } });
  // Read the body: otherwise the browser never hands it to the recording of REQ-029.
  await response.text();
  return response.status;
});

export async function sessionCookie(context) {
  return (await context.cookies(APP)).find((cookie) => cookie.name === '__Host-session');
}

/** HTTPS request from the test itself, not from the browser, with full certificate verification. */
export function https(url, { method = 'GET', headers = {}, form } = {}) {
  const target = new URL(url);
  const body = form ? new URLSearchParams(form).toString() : undefined;
  return new Promise((done, fail) => {
    const call = request({
      host: '127.0.0.1',
      servername: target.hostname,
      path: target.pathname + target.search,
      method,
      ca: material('ca.crt'),
      headers: {
        host: target.hostname,
        ...(body && { 'content-type': 'application/x-www-form-urlencoded', 'content-length': Buffer.byteLength(body) }),
        ...headers,
      },
    }, (response) => {
      let text = '';
      response.setEncoding('utf8');
      response.on('data', (chunk) => { text += chunk; });
      response.on('end', () => done({ status: response.statusCode, text }));
    });
    call.setTimeout(10_000, () => call.destroy(new Error('HTTPS request timed out')));
    call.on('error', fail);
    call.end(body);
  });
}

/** Status of an API call with an arbitrary session cookie value, to test values the browser no longer holds. */
export async function ordersStatusWithSession(value) {
  const response = await https(`${APP}/api/bestellungen`,
    { headers: { cookie: `__Host-session=${value}`, 'x-csrf': '1' } });
  return response.status;
}

export const clientSecret = () => material('client-secret');

const docker = (...args) => execFileSync('docker', args, { encoding: 'utf8', maxBuffer: 16 * 1024 * 1024 });

function containerOf(service) {
  const id = docker('ps', '-q', '--filter', `label=com.docker.compose.project=${process.env.E2E_PROJECT}`,
    '--filter', `label=com.docker.compose.service=${service}`).trim();
  expect(id !== '', `the ${service} container is running`).toBe(true);
  return id;
}

export const SERVICES = ['gateway', 'bff', 'order-api', 'keycloak', 'token-recorder'];

/** Complete log of a service. Never print it: it is what the tests search. */
export function logOf(service) {
  const logs = spawnSync('docker', ['logs', containerOf(service)], { encoding: 'utf8', maxBuffer: 16 * 1024 * 1024 });
  expect(logs.status === 0, `docker logs of ${service}`).toBe(true);
  return `${logs.stdout}${logs.stderr}`;
}

/** All tokens that Keycloak has issued so far, from the recorder in front of it: [{ access, refresh, id }]. */
export const issuedTokens = () => JSON.parse(docker('exec', containerOf('token-recorder'), 'wget', '-q', '-O', '-',
  'http://127.0.0.1:9099/'));

export const claim = (jwt, name) => JSON.parse(Buffer.from(jwt.split('.')[1], 'base64url'))[name];

/** How often the BFF has logged a successful refresh. The log itself is never printed. */
export const refreshCount = () => logOf('bff').split('Access token refreshed.').length - 1;

/** Calls the API until the BFF has refreshed the access token of the session once. */
export async function awaitRefresh(page) {
  const before = refreshCount();
  let state = 'waiting';
  await expect.poll(async () => {
    const status = await ordersStatus(page);
    if (status !== 200) state = `API answered ${status}`;
    else if (refreshCount() > before) state = 'refreshed';
    return state !== 'waiting';
  }, { timeout: 30_000, intervals: [1_000] }).toBe(true);
  expect(state).toBe('refreshed');
}
