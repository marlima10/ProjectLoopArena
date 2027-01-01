import { Injectable, inject } from '@angular/core';
import { Observable, defer, shareReplay } from 'rxjs';
import { AuthApi, CsrfToken } from './auth-api';

/** CSRF token of the session, read once. The STOMP CONNECT sends the same header. */
@Injectable({ providedIn: 'root' })
export class Csrf {
  private readonly api = inject(AuthApi);
  private current: Observable<CsrfToken> | null = null;

  token(): Observable<CsrfToken> {
    // A failed read is not replayed: shareReplay resets on error, so the next caller asks again.
    return defer(() => (this.current ??= this.api.csrf().pipe(shareReplay(1))));
  }

  forget(): void {
    this.current = null;
  }
}
