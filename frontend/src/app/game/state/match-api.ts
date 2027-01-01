import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';
import { DurableEvent } from './match-events';
import { MatchPhase, MatchSnapshot, isOver } from './match-snapshot';

/** What the player wants, never a result. Repeat it with the same commandId when the answer is lost. */
export interface ShotCommand {
  readonly commandId: string;
  readonly expectedStateVersion: number;
  readonly position: { readonly xMm: number; readonly yMm: number };
  readonly angleDeg: number;
  readonly powerPct: number;
  readonly spinDegPerSec: number;
}

/** Short state answered by the commands that do not launch. */
export interface MatchProgress {
  readonly phase: MatchPhase;
}

/** Stored events in order. While the last one is not `lastEventSeq`, there is another page. */
export interface EventPage {
  readonly items: readonly DurableEvent[];
  readonly lastEventSeq: number;
}

interface MatchHistory {
  readonly items: readonly { readonly matchId: string; readonly phase: MatchPhase }[];
}

/** Largest page the server accepts. */
const EVENT_PAGE_SIZE = 100;

@Injectable({ providedIn: 'root' })
export class MatchApi {
  private readonly http = inject(HttpClient);

  get(matchId: string): Observable<MatchSnapshot> {
    return this.http.get<MatchSnapshot>(matchUrl(matchId));
  }

  events(matchId: string, afterSeq: number): Observable<EventPage> {
    return this.http.get<EventPage>(`${matchUrl(matchId)}/events`, {
      params: { afterSeq, limit: EVENT_PAGE_SIZE },
    });
  }

  launch(matchId: string, command: ShotCommand): Observable<unknown> {
    return this.http.post(`${matchUrl(matchId)}/shots`, command);
  }

  readyForNextRound(matchId: string, roundNumber: number): Observable<MatchProgress> {
    return this.http.put<MatchProgress>(`${matchUrl(matchId)}/round-ready`, { roundNumber });
  }

  resign(matchId: string): Observable<MatchProgress> {
    return this.http.post<MatchProgress>(`${matchUrl(matchId)}/resign`, null);
  }

  /** A player is in one room at a time, so a match in progress is always the newest. */
  activeMatchId(): Observable<string | null> {
    return this.http
      .get<MatchHistory>('/api/v1/players/me/matches', { params: { page: 0, size: 1 } })
      .pipe(map(({ items }) => items.find((match) => !isOver(match.phase))?.matchId ?? null));
  }
}

function matchUrl(matchId: string): string {
  return `/api/v1/matches/${encodeURIComponent(matchId)}`;
}
