import {
  Observable,
  catchError,
  exhaustMap,
  map,
  of,
  startWith,
  switchMap,
  takeWhile,
  timeout,
  timer,
} from 'rxjs';
import { Problem, isTransient, problemOf } from './problem';

export type Update<T> = { readonly value: T } | { readonly problem: Problem };

const RESPONSE_LIMIT_MS = 10_000;

/** Reads now, on every `refresh` and every `intervalMs`. Ends when the server refuses the resource. */
export function pollUpdates<T>(
  read: () => Observable<T>,
  intervalMs: number,
  refresh: Observable<unknown>,
): Observable<Update<T>> {
  const readOnce = () =>
    read().pipe(
      timeout(RESPONSE_LIMIT_MS),
      map((value): Update<T> => ({ value })),
      catchError((error: unknown) => of<Update<T>>({ problem: problemOf(error) })),
    );
  return refresh.pipe(
    startWith(null),
    switchMap(() => timer(0, intervalMs).pipe(exhaustMap(readOnce))),
    takeWhile((update) => !('problem' in update) || isTransient(update.problem), true),
  );
}
