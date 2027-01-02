// Chromium and Firefox of Playwright against the running demo. Started by gate.mjs, which sets the E2E_* variables.
import { defineConfig } from '@playwright/test';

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
  // Outside the repository and removed by the gate.
  outputDir: `${process.env.E2E_HOME}/test-results`,
  // The browsers are started by tests/browser.mjs, which also sets the certificate trust and the name resolution.
  projects: [
    { name: 'chromium', use: { browserName: 'chromium' } },
    { name: 'firefox', use: { browserName: 'firefox' } },
  ],
  // No traces, videos or screenshots: they would contain tokens and passwords.
  use: { trace: 'off', video: 'off', screenshot: 'off' },
});
