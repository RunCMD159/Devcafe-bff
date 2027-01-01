// Launch settings of Chrome. Names are resolved inside the browser; the hosts file stays untouched.
import { join } from 'node:path';

export const APP = 'https://app.example.com';
export const LOGIN = 'https://login.example.com';
export const ISSUER = `${LOGIN}/realms/devcafe`;
// Invented demo user with documented password (demo/keycloak/README.md).
export const USER = { name: 'anna', password: 'anna-demo-2026' };

export function launchOptions(home) {
  return {
    args: [
      // Only the two demo names resolve: nothing leaves this machine.
      '--host-resolver-rules=MAP app.example.com 127.0.0.1, MAP login.example.com 127.0.0.1, MAP * ~NOTFOUND',
      '--no-proxy-server',
    ],
    // Own HOME: Chrome takes the trust of the demo authority from there and never from the real ~/.pki.
    env: { ...process.env, HOME: home, XDG_CONFIG_HOME: join(home, '.config'), XDG_DATA_HOME: join(home, '.local', 'share') },
  };
}
