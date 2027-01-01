import { ursache } from './fehler';

describe('Ursache eines Fehlers', () => {
  it.each([
    [401, 'abgemeldet'],
    [502, 'nicht-erreichbar'],
    [503, 'nicht-erreichbar'],
    [504, 'nicht-erreichbar'],
    [0, 'keine-verbindung'],
    [200, 'sonstiges'],
    [403, 'sonstiges'],
    [404, 'sonstiges'],
    [500, 'sonstiges'],
    [undefined, 'sonstiges'],
  ] as const)('REQ-045: ordnet den Status %s als „%s“ ein', (status, erwartet) => {
    expect(ursache(status)).toBe(erwartet);
  });
});
