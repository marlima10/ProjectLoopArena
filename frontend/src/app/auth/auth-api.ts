import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

export interface CurrentUser {
  readonly playerId: string;
  readonly displayName: string;
}

export interface CsrfToken {
  readonly headerName: string;
  readonly token: string;
}

export const AUTH_URL = '/api/v1/auth';

/** Opened by the browser itself: the server redirects to Keycloak. */
export const LOGIN_URL = '/oauth2/authorization/keycloak';

@Injectable({ providedIn: 'root' })
export class AuthApi {
  private readonly http = inject(HttpClient);

  me(): Observable<CurrentUser> {
    return this.http.get<CurrentUser>(`${AUTH_URL}/me`);
  }

  csrf(): Observable<CsrfToken> {
    return this.http.get<CsrfToken>(`${AUTH_URL}/csrf`);
  }

  logout(): Observable<unknown> {
    return this.http.post(`${AUTH_URL}/logout`, null);
  }
}
