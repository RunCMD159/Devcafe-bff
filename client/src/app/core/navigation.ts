import { InjectionToken } from '@angular/core';

/** Leaving the application; as a token so that tests do not really navigate. */
export const NAVIGATION = new InjectionToken<(address: string) => void>('NAVIGATION', {
  providedIn: 'root',
  factory: () => (address: string) => window.location.assign(address),
});
