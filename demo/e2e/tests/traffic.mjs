// Records what the browser sends and receives and searches it, and logs, for real secret values. Only places are ever
// reported, never content.
import { APP, ISSUER } from './browser.mjs';

const ID_TOKEN_PLACES = [
  { place: `${APP}/bff/logout`, part: 'POST response body' },
  { place: `${ISSUER}/protocol/openid-connect/logout`, part: 'request URL' },
];

export function record(context) {
  const entries = [];
  const pending = [];
  const unreadable = [];
  const place = (url) => {
    const { origin, pathname } = new URL(url);
    return `${origin}${pathname.replace(/\/resources\/[^/]+\//, '/resources/*/')}`;
  };
  const add = (url, part, text) => entries.push({ url, place: place(url), part, text: text ?? '' });
  context.on('request', (request) => {
    const url = request.url();
    add(url, 'request URL', url);
    add(url, 'request body', request.postData());
    pending.push(request.allHeaders().then((headers) => add(url, 'request headers', JSON.stringify(headers))));
  });
  context.on('response', (response) => {
    const url = response.url();
    const method = response.request().method();
    pending.push(response.headersArray().then((headers) => add(url, 'response headers', JSON.stringify(headers))));
    // The browser keeps no body of a redirect.
    if (response.status() < 300 || response.status() >= 400) {
      const failed = `${method} ${place(url)} ${response.status()}`;
      // Some bodies are never delivered; a read must not hang the test, and it must not go unnoticed.
      let timer;
      const limit = new Promise((_, reject) => { timer = setTimeout(reject, 5_000); });
      pending.push(Promise.race([response.text(), limit])
        .then((text) => add(url, `${method} response body`, text), () => {
          // Chromium has no body for a static file that it takes from its memory cache. Accepted only for files of the
          // login page whose content has already been read and recorded under the same address.
          const cached = new URL(url).pathname.startsWith('/resources/')
            && entries.some((entry) => entry.url === url && entry.part === `${method} response body`);
          if (!cached) unreadable.push(failed);
        })
        .finally(() => clearTimeout(timer)));
    }
  });
  context.on('console', (message) => entries.push({ url: APP, place: 'browser console', part: 'message', text: message.text() }));
  const settle = () => Promise.all(pending);

  /**
   * Chromium drops a response body as soon as the page leaves, as after the logout. This reads it through the DevTools
   * protocol while the page still waits for it, and passes the response on unchanged. Call the returned function after
   * the navigation. Firefox delivers such bodies itself.
   */
  async function keepBody(page, method, url) {
    if (context.browser()?.browserType().name() !== 'chromium') return async () => {};
    const devtools = await context.newCDPSession(page);
    let kept;
    devtools.on('Fetch.requestPaused', async ({ requestId, request, responseStatusCode }) => {
      if (request.method === method) {
        const { body, base64Encoded } = await devtools.send('Fetch.getResponseBody', { requestId });
        kept = { status: responseStatusCode, text: base64Encoded ? Buffer.from(body, 'base64').toString('utf8') : body };
      }
      await devtools.send('Fetch.continueRequest', { requestId });
    });
    await devtools.send('Fetch.enable', { patterns: [{ urlPattern: url, requestStage: 'Response' }] });
    return async () => {
      await devtools.detach();
      await settle();
      if (!kept) return;
      // Replace what the ordinary recording could or could not read of this response.
      const part = `${method} response body`;
      for (let i = entries.length - 1; i >= 0; i -= 1) {
        if (entries[i].url === url && entries[i].part === part) entries.splice(i, 1);
      }
      const failed = unreadable.indexOf(`${method} ${place(url)} ${kept.status}`);
      if (failed >= 0) unreadable.splice(failed, 1);
      add(url, part, kept.text);
    };
  }

  return { entries, unreadable, settle, keepBody };
}

const decoded = (text) => {
  try { return decodeURIComponent(text); } catch { return text; }
};

// The whole value, and for a JWT also its signature alone: this finds a token that was cut or re-assembled.
function needles(value) {
  const signature = value.split('.')[2];
  return signature?.length >= 20 ? [value, signature] : [value];
}

const contains = (text, value) => {
  const readable = decoded(text);
  return needles(value).some((needle) => text.includes(needle) || readable.includes(needle));
};

/**
 * Where do the secrets occur? secrets: [{ kind, value }]. Returns one text per hit, naming kind, part and place; values
 * that a place might carry itself are removed from it. "ID token" is tolerated at its two places of the logout.
 */
export function search(entries, secrets) {
  const hits = [];
  for (const entry of entries) {
    for (const { kind, value } of secrets) {
      if (!value || !contains(entry.text, value)) continue;
      if (kind === 'ID token' && ID_TOKEN_PLACES.some((p) => p.place === entry.place && p.part === entry.part)) continue;
      const where = secrets.reduce((text, secret) => (secret.value ? text.replaceAll(secret.value, '***') : text), entry.place);
      hits.push(`${kind} in ${entry.part} of ${where}`);
    }
  }
  return [...new Set(hits)];
}

/** How often each of the two places of the logout carries the given ID token. */
export const idTokenUses = (entries, value) => ID_TOKEN_PLACES
  .map((p) => entries.filter((e) => e.place === p.place && e.part === p.part && contains(e.text, value)).length);

// JWS (three parts) and JWE (five parts): catches tokens that the recorder of the real values does not know.
const JWT = /eyJ[A-Za-z0-9_-]+(?:\.[A-Za-z0-9_-]*){2,4}/g;

function kindOf(jwt) {
  const [header, payload] = jwt.split('.');
  try {
    if (JSON.parse(Buffer.from(header, 'base64url')).enc) return 'encrypted';
    return JSON.parse(Buffer.from(payload, 'base64url')).typ ?? 'without typ';
  } catch {
    return 'unreadable';
  }
}

/** Token-like values at unexpected places. */
export function unexpectedJwts(entries, loginOrigin) {
  const violations = new Set();
  for (const entry of entries) {
    for (const jwt of [...(entry.text.match(JWT) ?? []), ...(decoded(entry.text).match(JWT) ?? [])]) {
      const kind = kindOf(jwt);
      const expected = kind === 'ID' && ID_TOKEN_PLACES.some((p) => p.place === entry.place && p.part === entry.part);
      // Keycloak keeps own state in cookies and form addresses on its origin; those are not tokens of the application.
      const keycloakOwn = !['Bearer', 'Refresh', 'Offline', 'ID'].includes(kind) && entry.url.startsWith(`${loginOrigin}/`);
      if (!expected && !keycloakOwn) violations.add(`${kind} in ${entry.part} of ${entry.place}`);
    }
  }
  return [...violations];
}
