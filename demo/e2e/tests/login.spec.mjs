import { chromium, expect, test } from '@playwright/test';
import { APP, ISSUER, launchOptions } from './browser.mjs';
import { onLoginPage, sessionCookie, submitCredentials } from './helpers.mjs';

// Without this the other tests could not tell whether Chrome verifies certificates at all.
test('NFR-013: a Chrome without the demo authority refuses the certificate', async () => {
  const browser = await chromium.launch({ channel: 'chrome', ...launchOptions(process.env.E2E_UNTRUSTED_HOME) });
  try {
    const page = await browser.newPage();
    const failure = await page.goto(`${APP}/`).then(() => 'loaded', (error) => error.message);
    expect(failure).toContain('net::ERR_CERT_AUTHORITY_INVALID');
  } finally {
    await browser.close();
  }
});

test('REQ-025 REQ-026: Chrome sends __Host-login to the callback, login ends on the start page, orders load', async ({ page, context, browser }) => {
  test.info().annotations.push({ type: 'Chrome', description: browser.version() });
  await page.goto(`${APP}/`);
  await page.getByRole('link', { name: 'Anmelden' }).click();
  await page.waitForURL(onLoginPage);

  const pending = (await context.cookies(APP)).find((cookie) => cookie.name === '__Host-login');
  expect(Boolean(pending), 'Chrome stored __Host-login').toBe(true);
  expect({ sameSite: pending.sameSite, secure: pending.secure, httpOnly: pending.httpOnly, path: pending.path, domain: pending.domain })
    .toEqual({ sameSite: 'Strict', secure: true, httpOnly: true, path: '/', domain: 'app.example.com' });

  const callbackRequest = page.waitForRequest((request) => request.url().startsWith(`${APP}/bff/callback?`));
  await submitCredentials(page);
  const callback = await callbackRequest;
  const sent = (await callback.allHeaders()).cookie ?? '';
  // The core of the check: the headers Chrome really put on the wire, reduced to yes or no.
  expect(/(^|;\s*)__Host-login=/.test(sent), 'the callback request carries __Host-login').toBe(true);
  const response = await callback.response();
  expect(response.status()).toBe(303);
  expect((await response.allHeaders()).location).toBe('/');
  // Reached by the redirect after the form of Keycloak, not by a navigation of the test.
  expect(Boolean(callback.redirectedFrom()?.url().startsWith(`${ISSUER}/login-actions/authenticate?`))).toBe(true);

  await page.waitForURL(`${APP}/`);
  expect(Boolean(await sessionCookie(context)), 'session cookie set').toBe(true);
  expect((await context.cookies(APP)).some((cookie) => cookie.name === '__Host-login')).toBe(false);

  const apiRequest = page.waitForRequest(`${APP}/api/bestellungen`);
  await page.getByRole('button', { name: 'Bestellungen laden' }).click();
  expect((await apiRequest).headers()['x-csrf']).toBe('1');
  await expect(page.getByRole('status')).toHaveText('Bestellungen geladen.');
  await expect(page.getByRole('listitem').first()).toContainText('B-1001');
});
