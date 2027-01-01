/**
 * Only relative paths to the BFF get the CSRF header (REQ-034). Security: the start is checked against exactly these
 * prefixes. Absolute addresses, „//foreign“ and „/\foreign“ (the browser reads this like „//foreign“) never start like
 * that and cannot carry the header to a foreign origin.
 */
const OWN_PREFIXES = ['/bff/', '/api/'];

export function isOwnPath(url: string): boolean {
  return OWN_PREFIXES.some((prefix) => url.startsWith(prefix));
}
