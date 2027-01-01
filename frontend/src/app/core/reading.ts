import {
  Observable,
  catchError,
  defer,
  map,
  of,
  repeat,
  switchMap,
  takeWhile,
  timeout,
  timer,
} from 'rxjs';
import { retryDelayMs } from './backoff';
import { Problem, isTransient, problemOf } from './problem';

export type Update<T> = { readonly value: T } | { readonly problem: Problem };

/** After this, the answer counts as lost. */
export const RESPONSE_LIMIT_MS = 10_000;

/**
 * Reads at each request, leaving the previous read behind, and repeats it, with growing waits, until the server
 * answers. Ends when the server refuses the resource.
 */
export function readUpdates<T>(
  read: () => Observable<T>,
  requests: Observable<unknown>,
): Observable<Update<T>> {
  const readUntilAnswered = () =>
    readOnce(read).pipe(
      repeat({ delay: (count) => timer(retryDelayMs(count - 1)) }),
      takeWhile(isWorthRepeating, true),
    );
  return requests.pipe(
    switchMap(readUntilAnswered),
    takeWhile((update) => 'value' in update || isWorthRepeating(update), true),
  );
}

function readOnce<T>(read: () => Observable<T>): Observable<Update<T>> {
  return defer(read).pipe(
    timeout(RESPONSE_LIMIT_MS),
    map((value): Update<T> => ({ value })),
    catchError((error: unknown) => of<Update<T>>({ problem: problemOf(error) })),
  );
}

function isWorthRepeating<T>(update: Update<T>): boolean {
  return 'problem' in update && isTransient(update.problem);
}
