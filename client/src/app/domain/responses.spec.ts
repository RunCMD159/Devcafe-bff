import { readDisplayName, readOrders, readLogoutUrl } from './responses';

describe('Responses of the BFF', () => {
  it('REQ-044: reads the display name', () => {
    expect(readDisplayName({ anzeigename: 'Anna Beispiel' })).toBe('Anna Beispiel');
  });

  it.each([null, 'Anna', {}, { anzeigename: 5 }, { anzeigename: '' }])(
    'REQ-044: rejects an unusable user response (%j)',
    (response) => {
      expect(() => readDisplayName(response)).toThrow();
    },
  );

  it('REQ-044: reads the orders', () => {
    const order = { nummer: 'B-1001', artikel: 'Filterpapier', menge: 5 };
    expect(readOrders([order])).toEqual([{ number: 'B-1001', item: 'Filterpapier', quantity: 5 }]);
    expect(readOrders([])).toEqual([]);
  });

  it.each([null, {}, [null], [{ nummer: 'B-1', artikel: 'x', menge: '5' }]])(
    'REQ-044: rejects an unusable order response (%j)',
    (response) => {
      expect(() => readOrders(response)).toThrow();
    },
  );

  it('NFR-015: accepts an https address for the logout', () => {
    const address = 'https://login.example.com/realms/devcafe/protocol/openid-connect/logout?id_token_hint=x';
    expect(readLogoutUrl({ logoutUrl: address })).toBe(address);
  });

  it.each([
    'javascript:alert(1)',
    'data:text/html,x',
    'http://login.example.com/logout',
    '//login.example.com/logout',
    '/logout',
    'https://name:secret@login.example.com/logout',
    '',
  ])('NFR-015: rejects the logout address „%s“', (logoutUrl) => {
    expect(() => readLogoutUrl({ logoutUrl })).toThrow();
  });
});
