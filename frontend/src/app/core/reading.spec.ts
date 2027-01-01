import { HttpErrorResponse } from '@angular/common/http';
import { NEVER, Observable, Subject, of, throwError } from 'rxjs';
import { Update, readUpdates } from './reading';

describe('readUpdates', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => {
    vi.restoreAllMocks();
    vi.useRealTimers();
  });

  const failure = (status: number) => throwError(() => new HttpErrorResponse({ status }));

  function follow(read: () => Observable<string>) {
    const requests = new Subject<void>();
    const updates: Update<string>[] = [];
    const complete = vi.fn();
    readUpdates(read, requests).subscribe({ next: (update) => updates.push(update), complete });
    return { requests, updates, complete };
  }

  it('reads once for each request', () => {
    const read = vi.fn(() => of('state'));
    const { requests, updates } = follow(read);
    expect(read).not.toHaveBeenCalled();

    requests.next();
    vi.advanceTimersByTime(60_000);
    requests.next();

    expect(read).toHaveBeenCalledTimes(2);
    expect(updates).toEqual([{ value: 'state' }, { value: 'state' }]);
  });

  it('ignores the answer of a read that was replaced', () => {
    const answers = [new Subject<string>(), new Subject<string>()];
    let reads = 0;
    const { requests, updates } = follow(() => answers[reads++]);
    requests.next();
    requests.next();
    answers[0].next('old');
    answers[1].next('new');

    expect(updates).toEqual([{ value: 'new' }]);
  });

  it('repeats the read while the server fails or does not answer, waiting longer each time', () => {
    vi.spyOn(Math, 'random').mockReturnValue(1);
    const answers = [failure(503), NEVER, of('state')];
    const { requests, updates } = follow(() => answers.shift() ?? NEVER);
    requests.next();
    vi.advanceTimersByTime(1_000 + 10_000 + 1_999);
    expect(updates).toHaveLength(2);
    vi.advanceTimersByTime(1);

    expect(updates).toEqual([
      { problem: expect.objectContaining({ status: 503 }) as unknown },
      { problem: expect.objectContaining({ status: 0 }) as unknown },
      { value: 'state' },
    ]);
  });

  it('ends when the server refuses the resource', () => {
    const read = vi.fn(() => failure(404));
    const { requests, complete } = follow(read);
    requests.next();
    vi.advanceTimersByTime(5_000);

    expect(read).toHaveBeenCalledTimes(1);
    expect(complete).toHaveBeenCalled();
  });
});
