// Small helpers for operations.sh. Reads responses and tokens from standard input so that none of it appears on
// a command line. Writes tokens only into files, never into the output.
import { readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const [command, ...args] = process.argv.slice(2);
const input = readFileSync(0, 'utf8');
const payload = (jwt) => JSON.parse(Buffer.from(jwt.split('.')[1], 'base64url').toString('utf8'));
const field = (object, path) => path.split('.').reduce((o, k) => o?.[k], object);
const show = (value) => process.stdout.write(value === undefined ? '' : typeof value === 'object' ? JSON.stringify(value) : String(value));

if (command === 'json') {
  // One field of a JSON response.
  show(field(JSON.parse(input), args[0]));
} else if (command === 'store') {
  // Every named token into its own file; prints only the names of the missing ones.
  const response = JSON.parse(input);
  const [directory, ...names] = args;
  for (const name of names) {
    if (typeof response[name] === 'string') writeFileSync(join(directory, name), response[name], { mode: 0o600 });
    else process.stdout.write(`${name} `);
  }
} else if (command === 'claim') {
  // One claim of a JWT (without signature verification, only to look it up).
  show(field(payload(input), args[0]));
} else if (command === 'lifetime') {
  const t = payload(input);
  show(t.exp - t.iat);
} else if (command === 'form') {
  // Target address of the login form.
  const match = /<form[^>]*id="kc-form-login"[^>]*action="([^"]+)"/.exec(input)
    ?? /<form[^>]*action="([^"]+)"[^>]*method="post"/i.exec(input);
  show(match?.[1].replaceAll('&amp;', '&'));
} else {
  process.exit(2);
}
