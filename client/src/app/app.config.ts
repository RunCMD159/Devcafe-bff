import { provideHttpClient, withInterceptors, withNoXsrfProtection } from '@angular/common/http';
import { ApplicationConfig, provideBrowserGlobalErrorListeners } from '@angular/core';
import { csrfInterceptor } from './data/csrf.interceptor';

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    // Security: Angular's own XSRF protection would read cookies. Here the protection is provided by the X-CSRF header.
    provideHttpClient(withInterceptors([csrfInterceptor]), withNoXsrfProtection()),
  ],
};
