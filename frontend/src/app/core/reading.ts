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
} from 'rxjs';
import { Problem, isTransient, problemOf } from './problem';

export type Update<T> = { readonly value: T } | { readonly problem: Problem };

const RESPONSE_LIMIT_MS = 10_000;
const RETRY_MS = 2_000;

/**
 * Reads at each request, leaving the previous read behind, and repeats it until the server answers. Ends when the
 * server refuses the resource. Task 5.5 can replace the fixed wait with its backoff.
 */
export function readUpdates<T>(
  read: () => Observable<T>,
  requests: Observable<unknown>,
): Observable<Update<T>> {
  const readUntilAnswered = () =>
    readOnce(read).pipe(repeat({ delay: RETRY_MS }), takeWhile(isWorthRepeating, true));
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
