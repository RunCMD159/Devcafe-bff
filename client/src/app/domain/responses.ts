/** Checks the responses of the BFF instead of trusting their shape. */

export interface Order {
  readonly number: string;
  readonly item: string;
  readonly quantity: number;
}

function field(value: unknown, name: string): unknown {
  return typeof value === 'object' && value !== null ? (value as Record<string, unknown>)[name] : undefined;
}

function text(value: unknown, name: string): string {
  const content = field(value, name);
  if (typeof content !== 'string' || content === '') {
    throw new Error(`Response without „${name}“`);
  }
  return content;
}

/** The only place that knows the field name of the response of GET /bff/user. */
export function readDisplayName(response: unknown): string {
  return text(response, 'anzeigename');
}

export function readOrders(response: unknown): Order[] {
  if (!Array.isArray(response)) {
    throw new Error('Orders are not a list');
  }
  return response.map((entry: unknown) => {
    const quantity = field(entry, 'menge');
    if (typeof quantity !== 'number') {
      throw new Error('Response without „menge“');
    }
    return { number: text(entry, 'nummer'), item: text(entry, 'artikel'), quantity };
  });
}

/**
 * Security: the browser only navigates to absolute https addresses without credentials. „javascript:“ and „data:“ would
 * execute code, http would reveal the ID token in the address unencrypted. The client does not check the host: it does
 * not know the identity server, and the address comes from the own BFF.
 */
export function readLogoutUrl(response: unknown): string {
  const address = new URL(text(response, 'logoutUrl'));
  if (address.protocol !== 'https:' || address.username !== '' || address.password !== '') {
    throw new Error('Inadmissible logout address');
  }
  return address.href;
}
