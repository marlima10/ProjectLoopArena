import { Component, computed, inject, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Observable, catchError, firstValueFrom, of } from 'rxjs';
import { Session } from '../auth/session';
import { Problem, problemOf } from '../core/problem';
import { MatchApi } from '../game/state/match-api';
import { CurrentRoom } from './current-room';
import { parseInviteLink } from './invite-link';
import { RoomDetail, RoomList, RoomVisibility, RoomsApi } from './rooms-api';

@Component({
  selector: 'app-lobby-page',
  imports: [RouterLink],
  templateUrl: './lobby-page.html',
  styleUrl: './lobby-page.css',
})
export class LobbyPage {
  private readonly api = inject(RoomsApi);
  private readonly router = inject(Router);
  private readonly session = inject(Session);
  private readonly room = inject(CurrentRoom);

  protected readonly rooms = signal<RoomList | null>(null);
  protected readonly loading = signal(false);
  protected readonly listProblem = signal<Problem | null>(null);
  protected readonly busy = signal(false);
  /** Refusal to create or join. With ALREADY_IN_ROOM it carries the current room. */
  protected readonly problem = signal<Problem | null>(null);
  protected readonly linkRefused = signal(false);
  protected readonly activeMatchId = signal<string | null>(null);
  protected readonly currentRoomId = computed(() => this.problem()?.roomId ?? this.room.id());
  protected readonly suggestedName = `Sala de ${this.session.user()?.displayName ?? 'jogo'}`;
  protected readonly lastPage = computed(() => {
    const rooms = this.rooms();
    return rooms ? Math.max(0, Math.ceil(rooms.totalItems / rooms.size) - 1) : 0;
  });

  constructor() {
    void this.load(0);
    void this.findActiveMatch(inject(MatchApi));
  }

  protected async load(page: number): Promise<void> {
    this.loading.set(true);
    this.listProblem.set(null);
    try {
      this.rooms.set(await firstValueFrom(this.api.list(page)));
    } catch (error) {
      this.listProblem.set(problemOf(error));
    } finally {
      this.loading.set(false);
    }
  }

  protected create(event: Event, name: string, isPrivate: boolean): void {
    event.preventDefault();
    const visibility: RoomVisibility = isPrivate ? 'PRIVATE' : 'PUBLIC';
    void this.enter(this.api.create(name, visibility));
  }

  protected join(roomId: string): void {
    void this.enter(this.api.join(roomId, null));
  }

  protected openInvite(event: Event, link: string): void {
    event.preventDefault();
    const invite = parseInviteLink(link);
    this.linkRefused.set(!invite);
    if (invite) {
      void this.router.navigate(['/salas', invite.roomId], {
        fragment: `convite=${invite.code}`,
      });
    }
  }

  private async enter(request: Observable<RoomDetail>): Promise<void> {
    if (this.busy()) {
      return;
    }
    this.busy.set(true);
    this.problem.set(null);
    try {
      const room = await firstValueFrom(request);
      this.room.remember(room);
      await this.router.navigate(['/salas', room.id]);
    } catch (error) {
      this.problem.set(problemOf(error));
      void this.load(this.rooms()?.page ?? 0);
    } finally {
      this.busy.set(false);
    }
  }

  /** Only a shortcut; the lobby works without it. */
  private async findActiveMatch(matches: MatchApi): Promise<void> {
    this.activeMatchId.set(
      await firstValueFrom(matches.activeMatchId().pipe(catchError(() => of(null)))),
    );
  }
}
