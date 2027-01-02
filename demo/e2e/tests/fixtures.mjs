// "test" with a context that trusts the demo authority, in Chromium and in Firefox.
import { test as base } from '@playwright/test';
import { openBrowser } from './browser.mjs';

export { expect } from '@playwright/test';

export const test = base.extend({
  context: async ({ browserName }, use) => {
    const opened = await openBrowser(browserName);
    test.info().annotations.push({ type: 'browser', description: `${browserName} ${opened.version}` });
    await use(opened.context);
    await opened.close();
  },
});
