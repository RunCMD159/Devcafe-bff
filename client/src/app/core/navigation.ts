import { InjectionToken } from '@angular/core';

/** Verlassen der Anwendung; als Token, damit Tests nicht wirklich navigieren. */
export const NAVIGATION = new InjectionToken<(adresse: string) => void>('NAVIGATION', {
  providedIn: 'root',
  factory: () => (adresse: string) => window.location.assign(adresse),
});
