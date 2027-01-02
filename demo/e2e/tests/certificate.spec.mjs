import { APP, openBrowser } from './browser.mjs';
import { expect, test } from './fixtures.mjs';

const REFUSAL = { chromium: 'net::ERR_CERT_AUTHORITY_INVALID', firefox: 'SEC_ERROR_UNKNOWN_ISSUER' };

// Without this the other tests could not tell whether the browser verifies certificates at all.
test('NFR-013: a browser without the demo authority refuses the certificate', async ({ browserName }) => {
  const untrusted = await openBrowser(browserName, { trusted: false });
  try {
    const page = await untrusted.context.newPage();
    const failure = await page.goto(`${APP}/`).then(() => 'loaded', (error) => error.message);
    expect(failure).toContain(REFUSAL[browserName]);
  } finally {
    await untrusted.close();
  }
});
