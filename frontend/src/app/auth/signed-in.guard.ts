import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { ReturnPath } from './return-path';
import { Session } from './session';

/** Only spares the player from an empty page; the server authorizes every request. */
export const signedInGuard: CanActivateFn = async (_route, state) => {
  const session = inject(Session);
  const router = inject(Router);
  const returnPath = inject(ReturnPath);
  await session.load();
  if (session.status() === 'authenticated') {
    return true;
  }
  returnPath.save(state.url);
  const login = session.status() === 'anonymous' ? 'required' : undefined;
  return router.createUrlTree(['/'], { queryParams: { login } });
};
