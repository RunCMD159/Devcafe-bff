import { leseAnzeigename, leseBestellungen, leseLogoutAdresse } from './antworten';

describe('Antworten des BFF', () => {
  it('REQ-044: liest den Anzeigenamen', () => {
    expect(leseAnzeigename({ anzeigename: 'Anna Beispiel' })).toBe('Anna Beispiel');
  });

  it.each([null, 'Anna', {}, { anzeigename: 5 }, { anzeigename: '' }])(
    'REQ-044: weist eine unbrauchbare Benutzer-Antwort ab (%j)',
    (antwort) => {
      expect(() => leseAnzeigename(antwort)).toThrow();
    },
  );

  it('REQ-044: liest die Bestellungen', () => {
    const bestellung = { nummer: 'B-1001', artikel: 'Filterpapier', menge: 5 };
    expect(leseBestellungen([bestellung])).toEqual([bestellung]);
    expect(leseBestellungen([])).toEqual([]);
  });

  it.each([null, {}, [null], [{ nummer: 'B-1', artikel: 'x', menge: '5' }]])(
    'REQ-044: weist eine unbrauchbare Bestell-Antwort ab (%j)',
    (antwort) => {
      expect(() => leseBestellungen(antwort)).toThrow();
    },
  );

  it('NFR-015: nimmt eine https-Adresse für den Logout an', () => {
    const adresse = 'https://login.example.com/realms/devcafe/protocol/openid-connect/logout?id_token_hint=x';
    expect(leseLogoutAdresse({ logoutUrl: adresse })).toBe(adresse);
  });

  it.each([
    'javascript:alert(1)',
    'data:text/html,x',
    'http://login.example.com/logout',
    '//login.example.com/logout',
    '/logout',
    'https://name:geheim@login.example.com/logout',
    '',
  ])('NFR-015: weist die Logout-Adresse „%s“ ab', (logoutUrl) => {
    expect(() => leseLogoutAdresse({ logoutUrl })).toThrow();
  });
});
