// axe over the states of the client (NFR-018). Errors are produced by answering the API call in the browser.
import AxeBuilder from '@axe-core/playwright';
import { APP } from './browser.mjs';
import { expect, test } from './fixtures.mjs';
import { signIn } from './helpers.mjs';

const WCAG_22_AA = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'];

/** Rule ids and targets only: no page content in a failure. */
async function expectNoViolations(page, state) {
  for (const width of [1280, 320]) {
    await page.setViewportSize({ width, height: 800 });
    const result = await new AxeBuilder({ page }).withTags(WCAG_22_AA).analyze();
    expect(result.passes.length, `${state}: axe has checked something`).toBeGreaterThan(0);
    expect(result.violations.map((v) => `${state} at ${width} px: ${v.id} ${v.nodes.map((n) => n.target).join(' ')}`)).toEqual([]);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth),
      `${state}: no horizontal scrolling at ${width} px`).toBe(true);
  }
}

const broken = (route) => route.fulfill({ status: 502, contentType: 'application/problem+json', body: '{"status":502}' });

test('NFR-018: signed out', async ({ page }) => {
  await page.goto(`${APP}/`);
  await expect(page.getByRole('link', { name: 'Anmelden' })).toBeVisible();
  await expectNoViolations(page, 'signed out');
});

test('NFR-018: signed in, with orders, and the error of a failed load', async ({ page }) => {
  await signIn(page);
  await page.getByRole('button', { name: 'Bestellungen laden' }).click();
  await expect(page.getByRole('listitem').first()).toContainText('B-1001');
  await expectNoViolations(page, 'signed in');

  await page.route(`${APP}/api/bestellungen`, broken);
  await page.getByRole('button', { name: 'Bestellungen laden' }).click();
  await expect(page.getByRole('status')).toContainText('nicht erreichbar');
  await expectNoViolations(page, 'error');
});

test('NFR-018: error state with unknown login status', async ({ page }) => {
  await page.route(`${APP}/bff/user`, broken);
  await page.goto(`${APP}/`);
  await expect(page.getByRole('button', { name: 'Erneut versuchen' })).toBeVisible();
  await expectNoViolations(page, 'unknown status');
});
