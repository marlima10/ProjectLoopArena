import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { MatchSnapshot } from '../game/state/match-snapshot';

export type RoomVisibility = 'PUBLIC' | 'PRIVATE';

export interface RoomSummary {
  readonly id: string;
  readonly name: string;
  readonly ownerName: string;
}

export interface RoomList {
  readonly items: readonly RoomSummary[];
  readonly page: number;
  readonly size: number;
  readonly totalItems: number;
}

export interface RoomMember {
  readonly playerId: string;
  readonly displayName: string;
  readonly seat: number;
  readonly ready: boolean;
}

export interface RoomDetail {
  readonly id: string;
  readonly name: string;
  readonly visibility: RoomVisibility;
  readonly status: 'OPEN' | 'IN_MATCH' | 'CLOSED';
  readonly ownerPlayerId: string;
  readonly version: number;
  readonly members: readonly RoomMember[];
  /** Only in the answer that creates the code. */
  readonly inviteCode?: string;
  /** Only for the owner. */
  readonly inviteExpiresAt?: string;
}

const ROOMS_URL = '/api/v1/rooms';

@Injectable({ providedIn: 'root' })
export class RoomsApi {
  private readonly http = inject(HttpClient);

  list(page: number): Observable<RoomList> {
    return this.http.get<RoomList>(ROOMS_URL, { params: { page, size: 20 } });
  }

  create(name: string, visibility: RoomVisibility): Observable<RoomDetail> {
    return this.http.post<RoomDetail>(ROOMS_URL, { name, visibility, mode: 'SINGLE' });
  }

  get(roomId: string): Observable<RoomDetail> {
    return this.http.get<RoomDetail>(roomUrl(roomId));
  }

  join(roomId: string, inviteCode: string | null): Observable<RoomDetail> {
    return this.http.post<RoomDetail>(
      `${roomUrl(roomId)}/join`,
      inviteCode === null ? {} : { inviteCode },
    );
  }

  renewInvite(roomId: string): Observable<RoomDetail> {
    return this.http.post<RoomDetail>(`${roomUrl(roomId)}/invite`, null);
  }

  setReady(roomId: string, ready: boolean): Observable<RoomDetail> {
    return this.http.put<RoomDetail>(`${roomUrl(roomId)}/ready`, { ready });
  }

  leave(roomId: string): Observable<unknown> {
    return this.http.delete(`${roomUrl(roomId)}/members/me`);
  }

  start(roomId: string): Observable<MatchSnapshot> {
    return this.http.post<MatchSnapshot>(`${roomUrl(roomId)}/start`, null);
  }
}

function roomUrl(roomId: string): string {
  return `${ROOMS_URL}/${encodeURIComponent(roomId)}`;
}
