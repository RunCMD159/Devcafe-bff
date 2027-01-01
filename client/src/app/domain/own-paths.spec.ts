import { isOwnPath } from './own-paths';

describe('isOwnPath', () => {
  it.each(['/bff/user', '/bff/logout', '/api/bestellungen'])('REQ-034: %s is an own path', (url) => {
    expect(isOwnPath(url)).toBe(true);
  });

  it.each([
    '//foreign.example/api/bestellungen',
    '///foreign.example/bff/user',
    '/\\foreign.example/api/',
    '\\\\foreign.example/api/',
    'https://foreign.example/api/bestellungen',
    'https://app.example.com/api/bestellungen',
    'http://foreign.example/bff/user',
    ' //foreign.example/api/',
    'api/bestellungen',
    '/apix/bestellungen',
    '/bff',
    '/',
    '',
  ])('REQ-034: „%s“ gets no header', (url) => {
    expect(isOwnPath(url)).toBe(false);
  });
});
