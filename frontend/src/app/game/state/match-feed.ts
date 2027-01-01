import { Injectable, inject } from '@angular/core';
import {
  EMPTY,
  Observable,
  Subject,
  Subscriber,
  Subscription,
  distinctUntilChanged,
  switchMap,
  take,
  timer,
} from 'rxjs';
import { Update, readUpdates } from '../../core/reading';
import { CONFIRMATION_MS, Realtime, RealtimeSignal } from '../../core/realtime';
import { ServerClock } from '../../core/server-clock';
import { MatchApi } from './match-api';
import { MatchFrame, MatchNotice, isDurable, readFrame, readMatchMessage } from './match-events';
import { MatchSnapshot, isOver } from './match-snapshot';
import { MatchSync, SyncChange } from './match-sync';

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
      const reads = new Subject<void>();
      const following = new MatchFollower(screen, this.clock, () => reads.next());
      const authorized = new Subject<void>();
      const subscriptions = new Subscription();
      subscriptions.add(
        readUpdates(() => this.api.get(matchId), reads).subscribe({
          next: (update) => {
            following.receiveRead(update);
            if ('value' in update) {
              authorized.next();
            }
          },
          complete: () => screen.complete(),
        }),
      );
      // Only after the first read: a refused subscription would close the connection of the whole tab.
      subscriptions.add(
        authorized
          .pipe(
            take(1),
            switchMap(() => this.realtime.watch([eventsOf(matchId), framesOf(matchId)])),
          )
          .subscribe((signal) => following.receiveSignal(signal)),
      );
      subscriptions.add(following.lateFrames.subscribe(() => following.reportLateFrames()));
      subscriptions.add(following.confirmations.subscribe(() => following.read()));
      subscriptions.add(refresh.subscribe(() => following.read()));
      following.read();
      return subscriptions;
    });
  }
}

/** Turns what arrives about one match, by both ways, into the updates of the screen. */
class MatchFollower {
  private readonly sync = new MatchSync();
  private readonly expectedFrames = new Subject<string | null>();
  private readonly subscribed = new Subject<void>();
  private reading = false;

  readonly confirmations = this.subscribed.pipe(switchMap(() => timer(CONFIRMATION_MS)));
  readonly lateFrames = this.expectedFrames.pipe(
    distinctUntilChanged(),
    switchMap((frame) => (frame === null ? EMPTY : timer(LATE_FRAME_MS, LATE_READ_INTERVAL_MS))),
  );

  constructor(
    private readonly screen: Subscriber<MatchUpdate>,
    private readonly clock: ServerClock,
    private readonly requestRead: () => void,
  ) {}

  read(): void {
    this.reading = true;
    this.requestRead();
  }

  receiveRead(update: Update<MatchSnapshot>): void {
    if ('problem' in update) {
      // The same read is repeated until the server answers.
      this.screen.next(update);
      return;
    }
    this.reading = false;
    this.clock.observe(update.value.serverTime);
    this.screen.next({ syncing: false });
    this.show(this.sync.acceptSnapshot(update.value), false);
  }

  receiveSignal(signal: RealtimeSignal): void {
    switch (signal.type) {
      case 'subscribed':
        this.screen.next({ syncing: true });
        this.read();
        this.subscribed.next();
        break;
      case 'closed':
        this.screen.next({ present: null });
        if (signal.code === 'FORBIDDEN') {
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
    if (!this.reading) {
      this.read();
    }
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
    if (this.sync.incomplete && !this.reading) {
      this.screen.next({ syncing: true });
      this.read();
    }
  }
}

function eventsOf(matchId: string): string {
  return `/topic/matches/${matchId}/events`;
}

function framesOf(matchId: string): string {
  return `/topic/matches/${matchId}/frames`;
}
