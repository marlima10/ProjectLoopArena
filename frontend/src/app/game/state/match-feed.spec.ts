import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { Observable, Subject, Subscription } from 'rxjs';
import { Realtime, RealtimeSignal } from '../../core/realtime';
import { MATCH_ID, matchOf } from '../../testing/fixtures';
import { EventPage, MatchApi } from './match-api';
import { DurableEvent } from './match-events';
import { MatchFeed, MatchUpdate } from './match-feed';
import { MatchSnapshot } from './match-snapshot';

const EVENTS = `/topic/matches/${MATCH_ID}/events`;

interface Read<T> {
  readonly afterSeq: number | null;
  readonly answer: Subject<T>;
}

/** The server and the connection are simulated here, so the order of every answer is chosen by the test. */
describe('MatchFeed', () => {
  let snapshots: Read<MatchSnapshot>[];
  let pages: Read<EventPage>[];
  let watches: Subject<RealtimeSignal>[];
  let updates: MatchUpdate[];
  let ended: boolean;
  let refresh: Subject<void>;
  let watching: Subscription;

  beforeEach(() => {
    vi.useFakeTimers();
    vi.spyOn(Math, 'random').mockReturnValue(1);
    snapshots = [];
    pages = [];
    watches = [];
    updates = [];
    ended = false;
    refresh = new Subject();
    const pending = <T>(reads: Read<T>[], afterSeq: number | null): Observable<T> => {
      const read = { afterSeq, answer: new Subject<T>() };
      reads.push(read);
      return read.answer;
    };
    TestBed.configureTestingModule({
      providers: [
        {
          provide: MatchApi,
          useValue: {
            get: () => pending(snapshots, null),
            events: (_matchId: string, afterSeq: number) => pending(pages, afterSeq),
          },
        },
        {
          provide: Realtime,
          useValue: {
            watch: () => {
              const signals = new Subject<RealtimeSignal>();
              watches.push(signals);
              return signals;
            },
          },
        },
      ],
    });
    watching = TestBed.inject(MatchFeed)
      .watch(MATCH_ID, refresh)
      .subscribe({ next: (update) => updates.push(update), complete: () => (ended = true) });
  });

  afterEach(() => {
    watching.unsubscribe();
    expect(vi.getTimerCount()).toBe(0);
    vi.restoreAllMocks();
    vi.useRealTimers();
  });

  function last<T>(list: readonly T[]): T {
    const item = list.at(-1);
    if (item === undefined) {
      throw new Error('Nothing was requested');
    }
    return item;
  }

  function answerSnapshot(changes: Partial<MatchSnapshot> = {}): void {
    const { answer } = last(snapshots);
    answer.next(matchOf(changes));
    answer.complete();
  }

  function answerPage(lastEventSeq: number, ...items: DurableEvent[]): void {
    const { answer } = last(pages);
    answer.next({ items, lastEventSeq });
    answer.complete();
  }

  const failure = (status: number, code: string) =>
    new HttpErrorResponse({ status, error: { code } });

  /** One player after the other loses the turn: each event is the version that follows. */
  function expired(eventSeq: number): DurableEvent {
    return {
      schemaVersion: 1,
      type: 'TURN_EXPIRED',
      matchId: MATCH_ID,
      eventSeq,
      stateVersion: eventSeq - 3,
      serverTime: '2026-12-30T14:00:00Z',
      payload: { team: 'RED', attempt: eventSeq },
    };
  }

  const receive = (body: unknown) =>
    last(watches).next({ type: 'message', destination: EVENTS, body });
  const shown = () => updates.flatMap((update) => ('value' in update ? [update.value] : [])).at(-1);
  const syncing = () =>
    updates.flatMap((update) => ('syncing' in update ? [update.syncing] : [])).at(-1);

  function goLive(): void {
    answerSnapshot();
    last(watches).next({ type: 'subscribed' });
    answerSnapshot();
  }

  it('asks only for the missing events and applies what waited for them', () => {
    goLive();
    receive(expired(10));
    expect(syncing()).toBe(true);
    expect(pages.map(({ afterSeq }) => afterSeq)).toEqual([7]);

    answerPage(10, expired(8), expired(9));
    expect(shown()?.lastEventSeq).toBe(10);
    expect(syncing()).toBe(false);
    expect(snapshots).toHaveLength(2);
  });

  it('reads the next page while the server has more events', () => {
    goLive();
    receive(expired(11));
    answerPage(12, expired(8), expired(9));
    answerPage(12, expired(10), expired(11), expired(12));

    expect(pages.map(({ afterSeq }) => afterSeq)).toEqual([7, 9]);
    expect(shown()?.lastEventSeq).toBe(12);
  });

  it('uses one request for gaps that appear together, and another for what it did not fill', () => {
    goLive();
    receive(expired(9));
    receive(expired(12));
    receive(expired(9));
    expect(pages).toHaveLength(1);

    answerPage(9, expired(8), expired(9));
    expect(pages.map(({ afterSeq }) => afterSeq)).toEqual([7, 9]);
    answerPage(12, expired(10), expired(11), expired(12));
    expect(shown()?.lastEventSeq).toBe(12);
  });

  it('ignores a late page when the events already came by the connection', () => {
    goLive();
    receive(expired(9));
    receive(expired(8));
    receive(expired(10));
    answerPage(9, expired(8), expired(9));

    expect(shown()?.lastEventSeq).toBe(10);
    expect(syncing()).toBe(false);
  });

  it('reads the snapshot when the history expired', () => {
    goLive();
    receive(expired(10));
    last(pages).answer.error(failure(410, 'EVENT_HISTORY_EXPIRED'));
    expect(snapshots).toHaveLength(3);
    answerSnapshot({ lastEventSeq: 10, stateVersion: 7 });

    expect(shown()?.lastEventSeq).toBe(10);
    expect(ended).toBe(false);
  });

  it.each([
    ['an unknown type', { ...expired(8), type: 'ADDED_LATER' }],
    ['another schema', { ...expired(8), schemaVersion: 2 }],
    ['a version that does not follow', { ...expired(8), stateVersion: 9 }],
  ])('reads the snapshot after an event with %s', (_case, body) => {
    goLive();
    receive(body);

    expect(pages).toEqual([]);
    expect(snapshots).toHaveLength(3);
  });

  it('reads the snapshot when the page does not bring the missing event', () => {
    goLive();
    receive(expired(10));
    answerPage(10);

    expect(pages).toHaveLength(1);
    expect(snapshots).toHaveLength(3);
  });

  it('reads the snapshot after a failure to read the events', () => {
    goLive();
    receive(expired(10));
    last(pages).answer.error(failure(503, 'INTERNAL_ERROR'));
    vi.advanceTimersByTime(1_000);

    expect(pages).toHaveLength(1);
    expect(snapshots).toHaveLength(3);
  });

  it('waits longer each time while the snapshots do not close the gap', () => {
    goLive();
    receive(expired(10));
    // Without a connection there are no confirmation reads in the middle.
    last(watches).next({ type: 'closed', code: null });
    answerPage(10);
    answerSnapshot();
    vi.advanceTimersByTime(999);
    expect(snapshots).toHaveLength(3);
    vi.advanceTimersByTime(1);
    expect(snapshots).toHaveLength(4);
    answerSnapshot();
    vi.advanceTimersByTime(1_999);
    expect(snapshots).toHaveLength(4);
    vi.advanceTimersByTime(1);
    expect(snapshots).toHaveLength(5);

    answerSnapshot({ lastEventSeq: 10, stateVersion: 7 });
    expect(shown()?.lastEventSeq).toBe(10);
  });

  it('subscribes before it reads again, and keeps what arrives until the answer', () => {
    goLive();
    last(watches).next({ type: 'closed', code: null });
    last(watches).next({ type: 'subscribed' });
    expect(snapshots).toHaveLength(3);
    receive(expired(12));
    expect(shown()?.lastEventSeq).toBe(7);
    expect(pages).toEqual([]);

    answerSnapshot({ lastEventSeq: 11, stateVersion: 8 });
    expect(shown()?.lastEventSeq).toBe(12);
    expect(pages).toEqual([]);
  });

  it('keeps even the next event and its frames until the snapshot of the reconnection', () => {
    const shotStarted = {
      ...expired(8),
      type: 'SHOT_STARTED',
      payload: { shotId: 'shot-1', team: 'RED', attempt: 2 },
    };
    const frame = (frameSeq: number) => ({
      schemaVersion: 1,
      type: 'GAME_STATE_UPDATED',
      serverTime: '2026-12-30T14:00:00Z',
      shotId: 'shot-1',
      stateVersion: 5,
      frameSeq,
      tick: frameSeq * 9,
      discs: [],
    });
    const receiveFrame = (frameSeq: number) =>
      last(watches).next({
        type: 'message',
        destination: EVENTS.replace('/events', '/frames'),
        body: frame(frameSeq),
      });
    const framesShown = () =>
      updates.flatMap((update) => ('frame' in update ? [update.frame.frameSeq] : []));
    goLive();
    receive(shotStarted);
    receiveFrame(1);
    last(watches).next({ type: 'closed', code: null });
    last(watches).next({ type: 'subscribed' });
    const before = updates.length;
    receiveFrame(3);
    receiveFrame(5);
    receive({ ...expired(9), stateVersion: 6 });
    receive({ ...expired(10), stateVersion: 7 });
    expect(updates).toHaveLength(before);
    expect(shown()?.lastEventSeq).toBe(8);
    expect(pages).toEqual([]);

    answerSnapshot({ lastEventSeq: 9, stateVersion: 6, turnTeam: 'BLUE' });
    expect(shown()).toMatchObject({ lastEventSeq: 10, stateVersion: 7 });
    expect(framesShown()).toEqual([1]);
    expect(syncing()).toBe(false);
  });

  it('applies what it kept even if the snapshot of the reconnection is older than the screen', () => {
    goLive();
    receive(expired(8));
    last(watches).next({ type: 'closed', code: null });
    last(watches).next({ type: 'subscribed' });
    receive(expired(9));
    expect(shown()?.lastEventSeq).toBe(8);

    answerSnapshot({ lastEventSeq: 7 });
    expect(shown()?.lastEventSeq).toBe(9);
    expect(pages).toEqual([]);
  });

  it('keeps waiting for the snapshot while its read fails', () => {
    goLive();
    last(watches).next({ type: 'subscribed' });
    last(snapshots).answer.error(failure(503, 'INTERNAL_ERROR'));
    receive(expired(8));
    expect(shown()?.lastEventSeq).toBe(7);

    vi.advanceTimersByTime(1_000);
    answerSnapshot({ lastEventSeq: 8, stateVersion: 5 });
    expect(shown()?.lastEventSeq).toBe(8);
  });

  it('does not use a snapshot that was asked before the reconnection', () => {
    goLive();
    refresh.next();
    const old = last(snapshots);
    last(watches).next({ type: 'closed', code: null });
    last(watches).next({ type: 'subscribed' });
    answerSnapshot({ lastEventSeq: 12, stateVersion: 9 });
    old.answer.next(matchOf({ lastEventSeq: 8, stateVersion: 5 }));

    expect(shown()?.lastEventSeq).toBe(12);
  });

  it('asks the server if access remains before it subscribes again', () => {
    goLive();
    watches[0].next({ type: 'closed', code: 'FORBIDDEN' });
    expect(watches[0].observed).toBe(false);
    expect(watches).toHaveLength(1);

    answerSnapshot();
    expect(watches).toHaveLength(2);
    watches[1].next({ type: 'closed', code: 'FORBIDDEN' });
    last(snapshots).answer.error(failure(404, 'MATCH_NOT_FOUND'));
    expect(ended).toBe(true);
    expect(watches).toHaveLength(2);
  });

  it('reads a few times after the subscription and then stops', () => {
    goLive();
    for (let second = 0; second < 40; second++) {
      vi.advanceTimersByTime(1_000);
      if (last(snapshots).answer.observed) {
        answerSnapshot();
      }
    }

    expect(snapshots).toHaveLength(5);
  });

  it('asks for the state when the deadline passed and no event told what happened', () => {
    goLive();
    const answerWhenAsked = (ms: number) => {
      for (let waited = 0; waited < ms; waited += 1_000) {
        vi.advanceTimersByTime(1_000);
        if (last(snapshots).answer.observed) {
          answerSnapshot();
        }
      }
    };
    answerWhenAsked(46_000);
    const before = snapshots.length;
    vi.advanceTimersByTime(1_000);
    expect(snapshots).toHaveLength(before + 1);

    answerSnapshot({ lastEventSeq: 9, stateVersion: 5, deadlineAt: '2026-12-30T14:10:00Z' });
    vi.advanceTimersByTime(60_000);
    expect(snapshots).toHaveLength(before + 1);
  });
});
