// Real Google Chrome against the running demo. Started by gate.mjs, which sets the E2E_* variables.
import { defineConfig } from '@playwright/test';
import { launchOptions } from './tests/browser.mjs';

if (!process.env.E2E_HOME) throw new Error('Start the tests with "pnpm -C demo/e2e gate".');

export default defineConfig({
  testDir: 'tests',
  testMatch: '*.spec.mjs',
  // The tests share one identity server and read the log of one BFF: strictly one after the other, no retries.
  workers: 1,
  retries: 0,
  forbidOnly: true,
  timeout: 90_000,
  expect: { timeout: 15_000 },
  // Own reporter only: the built-in ones print URLs and values, which here carry codes and tokens.
  reporter: [['./redacting-reporter.mjs']],
  preserveOutput: 'never',
  use: {
    channel: 'chrome',
    launchOptions: launchOptions(process.env.E2E_HOME),
    // Certificate validation stays on. No traces, videos or screenshots: they would contain tokens and passwords.
    ignoreHTTPSErrors: false,
    trace: 'off',
    video: 'off',
    screenshot: 'off',
  },
});
