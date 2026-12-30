import { istEigenerPfad } from './eigene-pfade';

describe('istEigenerPfad', () => {
  it.each(['/bff/user', '/bff/logout', '/api/bestellungen'])('REQ-034: %s ist ein eigener Pfad', (url) => {
    expect(istEigenerPfad(url)).toBe(true);
  });

  it.each([
    '//fremd.example/api/bestellungen',
    '///fremd.example/bff/user',
    '/\\fremd.example/api/',
    '\\\\fremd.example/api/',
    'https://fremd.example/api/bestellungen',
    'https://app.example.com/api/bestellungen',
    'http://fremd.example/bff/user',
    ' //fremd.example/api/',
    'api/bestellungen',
    '/apix/bestellungen',
    '/bff',
    '/',
    '',
  ])('REQ-034: „%s“ bekommt keinen Header', (url) => {
    expect(istEigenerPfad(url)).toBe(false);
  });
});
