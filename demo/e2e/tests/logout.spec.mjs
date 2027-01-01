import { expect, test } from '@playwright/test';
import { APP, ISSUER } from './browser.mjs';
import { followLogoutUrl, onLoginPage, ordersStatus, ordersStatusWithSession, sessionCookie, signIn } from './helpers.mjs';

test('REQ-042: logoutUrl returns to the application and a new login asks for credentials again', async ({ page, context }) => {
  await signIn(page);
  expect(await ordersStatus(page)).toBe(200);
  const old = (await sessionCookie(context)).value;

  const logout = await page.evaluate(async () => {
    const response = await fetch('/bff/logout', { method: 'POST', headers: { 'X-CSRF': '1' } });
    return { status: response.status, logoutUrl: (await response.json()).logoutUrl };
  });
  expect(logout.status).toBe(200);
  expect(logout.logoutUrl.startsWith(`${ISSUER}/protocol/openid-connect/logout?`)).toBe(true);
  expect(Boolean(await sessionCookie(context)), 'session cookie deleted').toBe(false);
  expect(await ordersStatusWithSession(old)).toBe(401);

  await followLogoutUrl(page, logout.logoutUrl);
  await expect(page.getByRole('link', { name: 'Anmelden' })).toBeVisible();

  await page.getByRole('link', { name: 'Anmelden' }).click();
  // Without an SSO session Keycloak shows the form; with one it would come straight back.
  await page.waitForURL(onLoginPage);
  await expect(page.locator('#username')).toBeVisible();
  await expect(page.locator('#password')).toBeVisible();
  expect(Boolean(await sessionCookie(context)), 'no session without credentials').toBe(false);
});
