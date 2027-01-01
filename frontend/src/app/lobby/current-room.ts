import { Injectable, effect, inject, signal } from '@angular/core';
import { Session } from '../auth/session';
import { RoomDetail } from './rooms-api';

/** Room of the player in this tab, kept while the match is on screen. Lost on reload, like the invite code. */
@Injectable({ providedIn: 'root' })
export class CurrentRoom {
  private readonly currentId = signal<string | null>(null);
  private readonly currentInviteCode = signal<string | null>(null);

  readonly id = this.currentId.asReadonly();
  /** The server shows the code once, only to the owner. */
  readonly inviteCode = this.currentInviteCode.asReadonly();

  constructor() {
    const session = inject(Session);
    effect(() => {
      if (session.status() === 'anonymous') {
        this.forget();
      }
    });
  }

  remember(room: RoomDetail): void {
    if (room.id !== this.currentId()) {
      this.currentInviteCode.set(null);
    }
    this.currentId.set(room.id);
    if (room.inviteCode) {
      this.currentInviteCode.set(room.inviteCode);
    } else if (!room.inviteExpiresAt) {
      // Without the expiration, this player is not the owner or the invite was cancelled.
      this.currentInviteCode.set(null);
    }
  }

  forget(): void {
    this.currentId.set(null);
    this.currentInviteCode.set(null);
  }
}
