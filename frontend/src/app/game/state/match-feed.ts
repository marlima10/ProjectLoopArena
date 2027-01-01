import { Injectable, inject } from '@angular/core';
import {
  EMPTY,
  Observable,
  Subject,
  Subscriber,
  Subscription,
  catchError,
  distinctUntilChanged,
  expand,
  map,
  of,
  switchMap,
  throwError,
  timer,
} from 'rxjs';
import { retryDelayMs } from '../../core/backoff';
import { problemOf } from '../../core/problem';
import { Update, readUpdates } from '../../core/reading';
import { Realtime, RealtimeSignal, confirmationMoments } from '../../core/realtime';
import { ServerClock } from '../../core/server-clock';
import { EventPage, MatchApi } from './match-api';
import { MatchFrame, MatchNotice, isDurable, readFrame, readMatchMessage } from './match-events';
import { MatchSnapshot, isOver } from './match-snapshot';
import { Gap, MatchSync, SyncChange } from './match-sync';

/** A player without a connection, who loses the match if the server does not see them again in time. */
export interface Absence {
  readonly playerId: string;
  readonly graceDeadlineAt: string;
}

export type MatchUpdate =
  | Update<MatchSnapshot>
  /** Position in the shot of the current snapshot. Not live when it came in the snapshot itself. */
  | { readonly frame: MatchFrame; readonly live: boolean }
  /** The shot is still running and its frames are not arriving. */
  | { readonly framesLate: true }
  /** What is on screen may be old until the official state is read. */
  | { readonly syncing: boolean }
  | { readonly absent: Absence }
  /** Null when the connection is lost: nothing is known about the absences anymore. */
  | { readonly present: string | null };

/** Complete state, or the events that were missing. */
type MatchReading = { readonly snapshot: MatchSnapshot } | { readonly page: EventPage };

/** Time for the server to handle an expired deadline and for its events to arrive. */
const OVERDUE_MS = 2_000;
const LATE_FRAME_MS = 1_000;
const LATE_READ_INTERVAL_MS = 2_000;

/** Source of the official match state: REST snapshots and, between them, the events and frames of STOMP. */
@Injectable({ providedIn: 'root' })
export class MatchFeed {
  private readonly api = inject(MatchApi);
  private readonly realtime = inject(Realtime);
  private readonly clock = inject(ServerClock);

  /**
   * Emits the current state first and ends with the match, or when the server refuses it. `refresh` asks for a new
   * read after a command.
   */
  watch(matchId: string, refresh: Observable<void>): Observable<MatchUpdate> {
    return new Observable((screen) => {
      this.clock.reset();
      const reads = new Subject<number>();
      const following = new MatchFollower(screen, this.clock, (waitMs) => reads.next(waitMs));
      const subscriptions = new Subscription();
      subscriptions.add(
        readUpdates(
          () => this.read(matchId, following.missingAfter),
          reads.pipe(switchMap((waitMs) => (waitMs > 0 ? timer(waitMs) : of(null)))),
        ).subscribe({
          next: (update) => following.receiveRead(update),
          complete: () => screen.complete(),
        }),
      );
      // Only after the server showed the match: a refused subscription closes the connection of the whole tab.
      subscriptions.add(
        following.access
          .pipe(
            distinctUntilChanged(),
            switchMap((allowed) =>
              allowed ? this.realtime.watch([eventsOf(matchId), framesOf(matchId)]) : EMPTY,
            ),
          )
          .subscribe((signal) => following.receiveSignal(signal)),
      );
      subscriptions.add(following.lateFrames.subscribe(() => following.reportLateFrames()));
      subscriptions.add(following.overdue.subscribe(() => following.readIfIdle()));
      subscriptions.add(following.confirmations.subscribe(() => following.read()));
      subscriptions.add(refresh.subscribe(() => following.read()));
      following.read();
      return subscriptions;
    });
  }

  private read(matchId: string, missingAfter: number | null): Observable<MatchReading> {
    const readSnapshot = () => this.api.get(matchId).pipe(map((snapshot) => ({ snapshot })));
    if (missingAfter === null) {
      return readSnapshot();
    }
    return this.api.events(matchId, missingAfter).pipe(
      map((page) => ({ page })),
      catchError((error: unknown) =>
        problemOf(error).code === 'EVENT_HISTORY_EXPIRED'
          ? readSnapshot()
          : throwError(() => error),
      ),
    );
  }
}

/** Turns what arrives about one match, by both ways, into the updates of the screen. */
class MatchFollower {
  private readonly sync = new MatchSync();
  private readonly expectedFrames = new Subject<string | null>();
  private readonly deadlines = new Subject<string | null>();
  private readonly subscribed = new Subject<boolean>();
  private reading = false;
  private source: Gap = 'snapshot';
  /** Cursor when the last repair was asked, and how many others did not move it. */
  private repairedFrom: number | null = null;
  private uselessRepairs = 0;

  /** Whether the server lets this player follow the match, by the last answer it gave. */
  readonly access = new Subject<boolean>();
  readonly confirmations = this.subscribed.pipe(
    switchMap((subscribed) => (subscribed ? confirmationMoments : EMPTY)),
  );
  /** The deadline passed without an event, so the event was lost. */
  readonly overdue = this.deadlines.pipe(
    distinctUntilChanged(),
    switchMap((deadlineAt) =>
      deadlineAt === null
        ? EMPTY
        : timer(Math.max(0, this.clock.msUntil(deadlineAt) ?? 0) + OVERDUE_MS).pipe(
            expand((_, checks) => timer(retryDelayMs(checks + 2))),
          ),
    ),
  );
  readonly lateFrames = this.expectedFrames.pipe(
    distinctUntilChanged(),
    switchMap((frame) => (frame === null ? EMPTY : timer(LATE_FRAME_MS, LATE_READ_INTERVAL_MS))),
  );

  constructor(
    private readonly screen: Subscriber<MatchUpdate>,
    private readonly clock: ServerClock,
    private readonly requestRead: (waitMs: number) => void,
  ) {}

  /** Where to read the events from, or null to read the snapshot. */
  get missingAfter(): number | null {
    return this.source === 'events' ? this.sync.cursor : null;
  }

  /** Reads the snapshot, in place of any read that was already waiting for an answer. */
  read(): void {
    this.request('snapshot', 0);
  }

  readIfIdle(): void {
    if (!this.reading) {
      this.read();
    }
  }

  receiveRead(update: Update<MatchReading>): void {
    if ('problem' in update) {
      // The read is repeated until the server answers, always by the way that does not depend on the history.
      this.source = 'snapshot';
      this.screen.next(update);
      return;
    }
    this.reading = false;
    this.screen.next({ syncing: false });
    if ('page' in update.value) {
      this.show(this.sync.acceptPage(update.value.page), false);
    } else {
      this.clock.observe(update.value.snapshot.serverTime);
      this.show(this.sync.acceptSnapshot(update.value.snapshot), false);
    }
    this.access.next(true);
  }

  receiveSignal(signal: RealtimeSignal): void {
    switch (signal.type) {
      case 'subscribed':
        this.sync.awaitSnapshot();
        this.screen.next({ syncing: true });
        this.read();
        this.subscribed.next(true);
        break;
      case 'closed':
        this.subscribed.next(false);
        this.screen.next({ present: null });
        if (signal.code === 'FORBIDDEN') {
          // Not a network failure: the server has to show the match again before another subscription.
          this.access.next(false);
          this.read();
        }
        break;
      default:
        if (signal.destination.endsWith('/frames')) {
          this.receiveFrame(signal.body);
        } else {
          this.receiveMessage(signal.body);
        }
    }
  }

  reportLateFrames(): void {
    this.screen.next({ framesLate: true });
    this.readIfIdle();
  }

  private receiveFrame(body: unknown): void {
    const frame = readFrame(body);
    if (frame) {
      this.clock.observe(frame.serverTime);
      this.show(this.sync.acceptFrame(frame), true);
    }
  }

  private receiveMessage(body: unknown): void {
    const message = readMatchMessage(body);
    if (!message) {
      // Something happened that this version cannot read.
      this.read();
      return;
    }
    this.clock.observe(message.serverTime);
    if (isDurable(message)) {
      this.show(this.sync.acceptEvent(message), true);
    } else {
      this.receiveNotice(message);
    }
  }

  private receiveNotice(notice: MatchNotice): void {
    switch (notice.type) {
      case 'PLAYER_DISCONNECTED':
        this.screen.next({ absent: notice.payload });
        break;
      case 'PLAYER_RECONNECTED':
        this.screen.next({ present: notice.payload.playerId });
        break;
      case 'MATCH_RECOVERING':
        // Only the snapshot tells how the recovery is going.
        this.read();
        break;
    }
  }

  private show({ snapshot, frames }: SyncChange, live: boolean): void {
    if (snapshot) {
      this.screen.next({ value: snapshot });
    }
    frames.forEach((frame) => this.screen.next({ frame, live }));
    if (snapshot && isOver(snapshot.phase)) {
      this.screen.complete();
      return;
    }
    this.expectedFrames.next(this.sync.expectedFrame);
    this.deadlines.next(this.sync.deadlineAt);
    this.repair();
  }

  /** One read at a time; what it does not fill, or what was missed meanwhile, is asked after its answer. */
  private repair(): void {
    const { gap, cursor } = this.sync;
    if (gap === null) {
      this.repairedFrom = null;
      return;
    }
    if (this.reading) {
      return;
    }
    this.uselessRepairs = cursor === this.repairedFrom ? this.uselessRepairs + 1 : 0;
    this.repairedFrom = cursor;
    this.screen.next({ syncing: true });
    if (this.uselessRepairs === 0) {
      this.request(gap, 0);
    } else {
      this.request('snapshot', this.uselessRepairs > 1 ? retryDelayMs(this.uselessRepairs - 2) : 0);
    }
  }

  private request(source: Gap, waitMs: number): void {
    this.reading = true;
    this.source = source;
    this.requestRead(waitMs);
  }
}

function eventsOf(matchId: string): string {
  return `/topic/matches/${matchId}/events`;
}

function framesOf(matchId: string): string {
  return `/topic/matches/${matchId}/frames`;
}
