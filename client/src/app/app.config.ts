import { provideHttpClient, withInterceptors, withNoXsrfProtection } from '@angular/common/http';
import { ApplicationConfig, provideBrowserGlobalErrorListeners } from '@angular/core';
import { csrfInterceptor } from './data/csrf.interceptor';

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    // Sicherheit: Angulars eigener XSRF-Schutz würde Cookies lesen. Den Schutz leistet hier der Header X-CSRF.
    provideHttpClient(withInterceptors([csrfInterceptor]), withNoXsrfProtection()),
  ],
};
