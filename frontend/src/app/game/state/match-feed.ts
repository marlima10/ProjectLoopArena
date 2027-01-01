import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { Update, pollUpdates } from '../../core/polling';
import { MatchApi } from './match-api';
import { MatchSnapshot } from './match-snapshot';

/**
 * Source of the official match state. Task 5.4 provides an implementation that subscribes to STOMP
 * and reads the REST snapshot; the store and the screens only depend on this class.
 */
@Injectable({ providedIn: 'root', useFactory: () => inject(RestMatchFeed) })
export abstract class MatchFeed {
  /** Emits the current state first. `refresh` asks for a new read after a command. */
  abstract watch(matchId: string, refresh: Observable<void>): Observable<Update<MatchSnapshot>>;
}

const POLL_INTERVAL_MS = 2_000;

@Injectable({ providedIn: 'root' })
export class RestMatchFeed implements MatchFeed {
  private readonly api = inject(MatchApi);

  watch(matchId: string, refresh: Observable<void>): Observable<Update<MatchSnapshot>> {
    return pollUpdates(() => this.api.get(matchId), POLL_INTERVAL_MS, refresh);
  }
}
