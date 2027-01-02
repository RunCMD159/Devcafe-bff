// Launch settings of Chromium and Firefox. Names are resolved inside the browser; the hosts file stays untouched.
// Certificate validation stays on in both: each browser takes the trust of the demo authority from a throwaway place.
import { chromium, firefox } from '@playwright/test';
import { copyFileSync, mkdirSync, mkdtempSync } from 'node:fs';
import { join } from 'node:path';

export const APP = 'https://app.example.com';
export const LOGIN = 'https://login.example.com';
export const ISSUER = `${LOGIN}/realms/devcafe`;
// Invented demo user with documented password (demo/keycloak/README.md).
export const USER = { name: 'anna', password: 'anna-demo-2026' };

// Own HOME: never the real ~/.pki, ~/.mozilla or profile of the user.
const ownHome = (home) => ({
  ...process.env, HOME: home, XDG_CONFIG_HOME: join(home, '.config'), XDG_DATA_HOME: join(home, '.local', 'share'),
});

async function openChromium(trusted) {
  const browser = await chromium.launch({
    channel: 'chromium',
    args: [
      // Only the two demo names resolve: nothing leaves this machine.
      '--host-resolver-rules=MAP app.example.com 127.0.0.1, MAP login.example.com 127.0.0.1, MAP * ~NOTFOUND',
      '--no-proxy-server',
    ],
    // Chromium reads additional trust anchors from $HOME/.pki/nssdb.
    env: ownHome(trusted ? process.env.E2E_HOME : process.env.E2E_UNTRUSTED_HOME),
  });
  const context = await browser.newContext({ ignoreHTTPSErrors: false });
  return { context, version: browser.version(), close: () => browser.close() };
}

async function openFirefox(trusted) {
  // Firefox keeps its trust in the profile: a new temporary one per context, with the database of the demo copied in.
  const profiles = join(process.env.E2E_HOME, 'firefox-profiles');
  mkdirSync(profiles, { recursive: true });
  const profile = mkdtempSync(join(profiles, 'p-'));
  if (trusted) {
    for (const file of ['cert9.db', 'key4.db']) {
      copyFileSync(join(process.env.E2E_HOME, '.pki', 'nssdb', file), join(profile, file));
    }
  }
  const context = await firefox.launchPersistentContext(profile, {
    ignoreHTTPSErrors: false,
    env: ownHome(process.env.E2E_UNTRUSTED_HOME),
    firefoxUserPrefs: {
      // Every name is this machine: nothing leaves it.
      'network.dns.native-is-localhost': true,
      'network.dns.disableIPv6': true,
      'network.proxy.type': 0,
      'network.trr.mode': 5,
      // Only the database of the profile, never the certificate store of the machine.
      'security.enterprise_roots.enabled': false,
      'security.certerrors.mitm.auto_enable_enterprise_roots': false,
    },
  });
  return { context, version: context.browser()?.version() ?? 'unknown', close: () => context.close() };
}

export const openBrowser = (browserName, { trusted = true } = {}) =>
  (browserName === 'firefox' ? openFirefox(trusted) : openChromium(trusted));
