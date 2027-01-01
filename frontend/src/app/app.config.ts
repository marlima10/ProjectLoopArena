import { provideHttpClient, withInterceptors, withNoXsrfProtection } from '@angular/common/http';
import { ApplicationConfig, provideBrowserGlobalErrorListeners } from '@angular/core';
import { provideRouter, withComponentInputBinding } from '@angular/router';
import { routes } from './app.routes';
import { csrfInterceptor, sessionInterceptor } from './auth/auth-interceptors';

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    provideRouter(routes, withComponentInputBinding()),
    // The server gives the CSRF token by GET /auth/csrf, not by the cookie Angular looks for.
    provideHttpClient(
      withNoXsrfProtection(),
      withInterceptors([sessionInterceptor, csrfInterceptor]),
    ),
  ],
};
