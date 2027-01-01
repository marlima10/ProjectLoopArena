import { Injectable, inject } from '@angular/core';
import {
  EMPTY,
  Observable,
  Subject,
  Subscriber,
  Subscription,
  distinctUntilChanged,
  map,
  switchMap,
  timer,
} from 'rxjs';
import { Session } from '../auth/session';
import { Update, readUpdates } from '../core/reading';
import { Realtime, RealtimeSignal, confirmationMoments } from '../core/realtime';
import { RoomEvent, applyRoomEvent, readRoomMessage } from './room-events';
import { RoomDetail, RoomsApi } from './rooms-api';

export type RoomUpdate =
  | Update<RoomDetail>
  /** The match this player has to join; it arrives once, even if this player started it. */
  | { readonly startedMatchId: string }
  /** What is on screen may be old until the room is read. */
  | { readonly syncing: boolean };

/** Only members receive the events. Whoever is still deciding to join sees the room by REST. */
const VISITOR_INTERVAL_MS = 3_000;

/** Source of the room state: REST reads and, for the members, the room events of STOMP. */
@Injectable({ providedIn: 'root' })
export class RoomFeed {
  private readonly api = inject(RoomsApi);
  private readonly realtime = inject(Realtime);
  private readonly playerId = inject(Session).playerId;

  /** Emits the current state first. `refresh` asks for a new read after a command. */
  watch(roomId: string, refresh: Observable<void>): Observable<RoomUpdate> {
    return new Observable((screen) => {
      const reads = new Subject<void>();
      const following = new RoomFollower(screen, this.playerId, () => reads.next());
      const subscriptions = new Subscription();
      subscriptions.add(
        following.membership
          .pipe(
            distinctUntilChanged(),
            switchMap((member) =>
              member
                ? this.realtime.watch([`/topic/rooms/${roomId}/events`])
                : timer(VISITOR_INTERVAL_MS, VISITOR_INTERVAL_MS).pipe(map(() => null)),
            ),
          )
          .subscribe((signal) => following.receiveSignal(signal)),
      );
      subscriptions.add(following.confirmations.subscribe(() => following.read()));
      subscriptions.add(refresh.subscribe(() => following.read()));
      subscriptions.add(
        readUpdates(() => this.api.get(roomId), reads).subscribe({
          next: (update) => following.receiveRead(update),
          complete: () => screen.complete(),
        }),
      );
      following.read();
      return subscriptions;
    });
  }
}

/** Turns what arrives about one room, by both ways, into the updates of the screen. */
class RoomFollower {
  private room: RoomDetail | null = null;
  private reading = false;
  private readonly subscribed = new Subject<boolean>();

  /** Whether this player is in the room, by each read. */
  readonly membership = new Subject<boolean>();
  readonly confirmations = this.subscribed.pipe(
    switchMap((subscribed) => (subscribed ? confirmationMoments : EMPTY)),
  );

  constructor(
    private readonly screen: Subscriber<RoomUpdate>,
    private readonly playerId: () => string | null,
    private readonly requestRead: () => void,
  ) {}

  read(): void {
    this.reading = true;
    this.requestRead();
  }

  receiveRead(update: Update<RoomDetail>): void {
    if ('problem' in update) {
      this.screen.next(update);
      return;
    }
    this.reading = false;
    this.screen.next({ syncing: false });
    if (!this.room || update.value.version >= this.room.version) {
      this.room = update.value;
    }
    this.screen.next({ value: this.room });
    this.membership.next(this.room.members.some(({ playerId }) => playerId === this.playerId()));
  }

  /** Null when it is time for a visitor to read again. */
  receiveSignal(signal: RealtimeSignal | null): void {
    if (signal === null) {
      if (!this.reading) {
        this.read();
      }
      return;
    }
    switch (signal.type) {
      case 'subscribed':
        this.screen.next({ syncing: true });
        this.read();
        this.subscribed.next(true);
        break;
      case 'closed':
        this.subscribed.next(false);
        if (signal.code === 'FORBIDDEN') {
          // Not a network failure: the server has to show this player as a member before another subscription.
          this.membership.next(false);
          this.read();
        }
        break;
      default:
        this.receiveMessage(signal.body);
    }
  }

  private receiveMessage(body: unknown): void {
    const message = readRoomMessage(body);
    if (!message) {
      this.read();
    } else if (message.type === 'MATCH_STARTED') {
      this.screen.next({ startedMatchId: message.matchId });
    } else {
      this.receiveEvent(message);
    }
  }

  private receiveEvent(event: RoomEvent): void {
    if (!this.room || event.roomVersion <= this.room.version) {
      return;
    }
    const next = applyRoomEvent(this.room, event);
    if (next) {
      this.room = next;
      this.screen.next({ value: next });
    } else {
      this.read();
    }
  }
}
