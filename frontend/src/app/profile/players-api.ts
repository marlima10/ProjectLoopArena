import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

export interface PlayerProfile {
  readonly id: string;
  readonly displayName: string;
}

@Injectable({ providedIn: 'root' })
export class PlayersApi {
  private readonly http = inject(HttpClient);

  rename(displayName: string): Observable<PlayerProfile> {
    return this.http.patch<PlayerProfile>('/api/v1/players/me', { displayName });
  }
}
