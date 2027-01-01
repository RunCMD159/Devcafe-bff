import { HttpInterceptorFn } from '@angular/common/http';
import { isOwnPath } from '../domain/own-paths';

/**
 * Security (REQ-034): a custom header can be sent by foreign pages only after a CORS preflight, which the BFF does not
 * permit. It therefore goes exclusively to own paths.
 */
export const csrfInterceptor: HttpInterceptorFn = (request, next) =>
  next(isOwnPath(request.url) ? request.clone({ setHeaders: { 'X-CSRF': '1' } }) : request);
