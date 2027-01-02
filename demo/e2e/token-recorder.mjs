// Test instrument only, never part of the demo: a relay in front of Keycloak that remembers the tokens of the token
// endpoint, so that the browser tests can search for the real values (REQ-029, NFR-016). It keeps them in memory, writes
// nothing and answers only inside its own network namespace.
import { createServer, request } from 'node:http';

const UPSTREAM_PORT = Number(process.env.UPSTREAM_PORT);
const issued = [];

createServer((incoming, outgoing) => {
  const tokenCall = incoming.url.split('?')[0].endsWith('/protocol/openid-connect/token');
  const headers = { ...incoming.headers };
  if (tokenCall) delete headers['accept-encoding'];
  const upstream = request({
    host: '127.0.0.1', port: UPSTREAM_PORT, method: incoming.method, path: incoming.url, headers,
  }, (response) => {
    outgoing.writeHead(response.statusCode, response.rawHeaders);
    const chunks = [];
    response.on('data', (chunk) => {
      if (tokenCall) chunks.push(chunk);
    });
    response.on('end', () => {
      if (!tokenCall || response.statusCode !== 200) return;
      try {
        const body = JSON.parse(Buffer.concat(chunks).toString('utf8'));
        issued.push({ access: body.access_token, refresh: body.refresh_token, id: body.id_token });
      } catch {
        // Not JSON: nothing to remember. The tests fail if no token was seen.
      }
    });
    response.pipe(outgoing);
  });
  upstream.on('error', () => outgoing.destroy());
  incoming.pipe(upstream);
}).listen(Number(process.env.LISTEN_PORT), '0.0.0.0');

createServer((_, response) => response.end(JSON.stringify(issued))).listen(Number(process.env.READ_PORT), '127.0.0.1');
