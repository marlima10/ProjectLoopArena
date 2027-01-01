import { HttpErrorResponse } from '@angular/common/http';
import { NEVER, Subject, of, throwError } from 'rxjs';
import { Update, pollUpdates } from './polling';

describe('pollUpdates', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  const failure = (status: number) => throwError(() => new HttpErrorResponse({ status }));

  it('reads now, at each interval and on refresh', () => {
    const read = vi.fn(() => of('state'));
    const refresh = new Subject<void>();
    const subscription = pollUpdates(read, 1000, refresh).subscribe();
    vi.advanceTimersByTime(0);
    expect(read).toHaveBeenCalledTimes(1);

    vi.advanceTimersByTime(1000);
    expect(read).toHaveBeenCalledTimes(2);

    refresh.next();
    vi.advanceTimersByTime(0);
    expect(read).toHaveBeenCalledTimes(3);
    subscription.unsubscribe();
  });

  it('reports a failure of the server and recovers from it', () => {
    const answers = [failure(503), of('state')];
    const updates: Update<string>[] = [];
    const subscription = pollUpdates(() => answers.shift() ?? NEVER, 1000, NEVER).subscribe(
      (update) => updates.push(update),
    );
    vi.advanceTimersByTime(1000);

    expect(updates).toEqual([
      { problem: expect.objectContaining({ status: 503 }) as unknown },
      { value: 'state' },
    ]);
    subscription.unsubscribe();
  });

  it('gives up on a request without an answer', () => {
    const updates: Update<string>[] = [];
    const subscription = pollUpdates<string>(() => NEVER, 1000, NEVER).subscribe((update) =>
      updates.push(update),
    );
    vi.advanceTimersByTime(10_000);

    expect(updates).toEqual([{ problem: expect.objectContaining({ status: 0 }) as unknown }]);
    subscription.unsubscribe();
  });

  it('stops when the server refuses the resource', () => {
    const read = vi.fn(() => failure(404));
    const complete = vi.fn();
    pollUpdates(read, 1000, NEVER).subscribe({ complete });
    vi.advanceTimersByTime(5000);

    expect(read).toHaveBeenCalledTimes(1);
    expect(complete).toHaveBeenCalled();
  });
});
