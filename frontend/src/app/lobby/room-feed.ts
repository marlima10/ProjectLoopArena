import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { Update, pollUpdates } from '../core/polling';
import { RoomDetail, RoomsApi } from './rooms-api';

/** Source of the room state. Task 5.4 can replace the implementation with the room events of STOMP. */
@Injectable({ providedIn: 'root', useFactory: () => inject(RestRoomFeed) })
export abstract class RoomFeed {
  /** Emits the current state first. `refresh` asks for a new read after a command. */
  abstract watch(roomId: string, refresh: Observable<void>): Observable<Update<RoomDetail>>;
}

const POLL_INTERVAL_MS = 3_000;

@Injectable({ providedIn: 'root' })
export class RestRoomFeed implements RoomFeed {
  private readonly api = inject(RoomsApi);

  watch(roomId: string, refresh: Observable<void>): Observable<Update<RoomDetail>> {
    return pollUpdates(() => this.api.get(roomId), POLL_INTERVAL_MS, refresh);
  }
}
