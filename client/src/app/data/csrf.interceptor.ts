import { HttpInterceptorFn } from '@angular/common/http';
import { istEigenerPfad } from '../domain/eigene-pfade';

/**
 * Sicherheit (REQ-034): Ein eigener Header lässt sich von fremden Seiten nur nach einem CORS-Preflight
 * senden, den das BFF nicht freigibt. Er geht deshalb ausschließlich an eigene Pfade.
 */
export const csrfInterceptor: HttpInterceptorFn = (anfrage, weiter) =>
  weiter(istEigenerPfad(anfrage.url) ? anfrage.clone({ setHeaders: { 'X-CSRF': '1' } }) : anfrage);
