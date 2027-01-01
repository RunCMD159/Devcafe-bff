import { errorCause } from './errors';

describe('Cause of an error', () => {
  it.each([
    [401, 'logged-out'],
    [502, 'unreachable'],
    [503, 'unreachable'],
    [504, 'unreachable'],
    [0, 'no-connection'],
    [200, 'other'],
    [403, 'other'],
    [404, 'other'],
    [500, 'other'],
    [undefined, 'other'],
  ] as const)('REQ-045: classifies status %s as „%s“', (status, expected) => {
    expect(errorCause(status)).toBe(expected);
  });
});
