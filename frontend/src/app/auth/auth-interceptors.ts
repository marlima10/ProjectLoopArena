import { HttpErrorResponse, HttpInterceptorFn, HttpRequest } from '@angular/common/http';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { catchError, switchMap, tap, throwError } from 'rxjs';
import { problemOf } from '../core/problem';
import { AUTH_URL } from './auth-api';
import { Csrf } from './csrf';
import { ReturnPath } from './return-path';
import { Session } from './session';

/** Adds the CSRF header to changes. A refused token is renewed once: the server had not run the request. */
export const csrfInterceptor: HttpInterceptorFn = (request, next) => {
  if (request.method === 'GET') {
    return next(request);
  }
  const csrf = inject(Csrf);
  const send = () => csrf.token().pipe(switchMap((token) => next(withToken(request, token))));
  return send().pipe(
    catchError((error: unknown) => {
      if (problemOf(error).code !== 'CSRF_INVALID') {
        return throwError(() => error);
      }
      csrf.forget();
      return send();
    }),
  );
};

function withToken(
  request: HttpRequest<unknown>,
  token: { headerName: string; token: string },
): HttpRequest<unknown> {
  return request.clone({ setHeaders: { [token.headerName]: token.token } });
}

/** Sends the player to the login notice when the session ends in the middle of the game. */
export const sessionInterceptor: HttpInterceptorFn = (request, next) => {
  const session = inject(Session);
  const router = inject(Router);
  const returnPath = inject(ReturnPath);
  return next(request).pipe(
    tap({
      error: (error: unknown) => {
        const expired = error instanceof HttpErrorResponse && error.status === 401;
        if (expired && session.status() === 'authenticated') {
          session.end();
          if (request.url !== `${AUTH_URL}/logout`) {
            returnPath.save(router.url);
            void router.navigate(['/'], { queryParams: { login: 'expired' } });
          }
        }
      },
    }),
  );
};
