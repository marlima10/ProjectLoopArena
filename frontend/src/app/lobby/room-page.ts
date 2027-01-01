import { DatePipe } from '@angular/common';
import { Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Observable, Subject, catchError, firstValueFrom, map, of, switchMap } from 'rxjs';
import { Session } from '../auth/session';
import { Problem, isTransient, problemOf } from '../core/problem';
import { RealtimeStatusLine } from '../core/realtime-status';
import { MatchApi } from '../game/state/match-api';
import { CurrentRoom } from './current-room';
import { inviteCodeFrom, inviteLink } from './invite-link';
import { RoomFeed, RoomUpdate } from './room-feed';
import { RoomDetail, RoomsApi } from './rooms-api';

@Component({
  selector: 'app-room-page',
  imports: [DatePipe, RealtimeStatusLine, RouterLink],
  templateUrl: './room-page.html',
  styleUrl: './room-page.css',
})
export class RoomPage {
  /** From the route. */
  readonly roomId = input.required<string>();

  private readonly api = inject(RoomsApi);
  private readonly matches = inject(MatchApi);
  private readonly feed = inject(RoomFeed);
  private readonly router = inject(Router);
  private readonly current = inject(CurrentRoom);
  private readonly playerId = inject(Session).playerId;
  private readonly roomIds = new Subject<string>();
  private readonly refresh = new Subject<void>();
  private findingMatch = false;

  protected readonly room = signal<RoomDetail | null>(null);
  protected readonly feedProblem = signal<Problem | null>(null);
  protected readonly problem = signal<Problem | null>(null);
  protected readonly busy = signal(false);
  protected readonly activeMatchId = signal<string | null>(null);
  protected readonly syncing = signal(false);
  protected readonly copied = signal<string | null>(null);

  private readonly receivedCode = toSignal(
    inject(ActivatedRoute).fragment.pipe(map(inviteCodeFrom)),
    { initialValue: null },
  );
  /** The server answers the same 404 for a private room and for one that does not exist. */
  protected readonly invited = computed(
    () => this.receivedCode() !== null && this.feedProblem()?.code === 'ROOM_NOT_FOUND',
  );
  protected readonly offline = computed(() => {
    const problem = this.feedProblem();
    return problem !== null && isTransient(problem);
  });

  protected readonly me = computed(
    () => this.room()?.members.find(({ playerId }) => playerId === this.playerId()) ?? null,
  );
  protected readonly owner = computed(
    () => this.me() !== null && this.room()?.ownerPlayerId === this.playerId(),
  );
  protected readonly allReady = computed(() => {
    const members = this.room()?.members ?? [];
    return members.length === 2 && members.every(({ ready }) => ready);
  });
  /** ADR 021: the first seat plays red and the second plays blue. */
  protected readonly seats = computed(() =>
    [1, 2].map((seat) => ({
      seat,
      team: seat === 1 ? 'Vermelho' : 'Azul',
      member: this.room()?.members.find((member) => member.seat === seat) ?? null,
    })),
  );
  protected readonly link = computed(() => {
    const code = this.current.inviteCode();
    return code && this.owner() && this.current.id() === this.roomId()
      ? inviteLink({ roomId: this.roomId(), code })
      : null;
  });

  constructor() {
    this.roomIds
      .pipe(
        switchMap((roomId) => this.feed.watch(roomId, this.refresh)),
        takeUntilDestroyed(),
      )
      .subscribe((update) => this.receive(update));
    effect(() => {
      const roomId = this.roomId();
      untracked(() => this.follow(roomId));
    });
  }

  protected join(): void {
    void this.run(this.api.join(this.roomId(), this.receivedCode()), (room) => {
      this.show(room);
      // Takes the used code out of the address bar and starts reading the room again.
      void this.router.navigate([], { replaceUrl: true });
      this.roomIds.next(room.id);
    });
  }

  protected setReady(ready: boolean): void {
    void this.run(this.api.setReady(this.roomId(), ready), (room) => this.show(room));
  }

  protected renewInvite(): void {
    void this.run(this.api.renewInvite(this.roomId()), (room) => {
      this.copied.set(null);
      this.show(room);
    });
  }

  protected leave(): void {
    void this.run(this.api.leave(this.roomId()), () => {
      this.current.forget();
      void this.router.navigate(['/salas']);
    });
  }

  protected start(): void {
    void this.run(this.api.start(this.roomId()), ({ matchId }) => this.openMatch(matchId));
  }

  private openMatch(matchId: string): void {
    void this.router.navigate(['/partidas', matchId]);
  }

  protected async copy(link: HTMLInputElement): Promise<void> {
    try {
      await navigator.clipboard.writeText(link.value);
      this.copied.set('Link copiado.');
    } catch {
      link.select();
      this.copied.set('Não foi possível copiar. O link está selecionado: copie manualmente.');
    }
  }

  private follow(roomId: string): void {
    this.room.set(null);
    this.feedProblem.set(null);
    this.problem.set(null);
    this.activeMatchId.set(null);
    this.copied.set(null);
    this.syncing.set(false);
    this.roomIds.next(roomId);
  }

  private receive(update: RoomUpdate): void {
    if ('syncing' in update) {
      this.syncing.set(update.syncing);
    } else if ('startedMatchId' in update) {
      // Who started the match already goes there with the answer of the command; the address is the same.
      this.openMatch(update.startedMatchId);
    } else if ('problem' in update) {
      this.feedProblem.set(update.problem);
      if (!isTransient(update.problem)) {
        this.room.set(null);
      }
    } else {
      this.show(update.value);
    }
  }

  private show(room: RoomDetail): void {
    this.feedProblem.set(null);
    // An answer that left the server before the last command may arrive after it.
    if (room.version < (this.room()?.version ?? 0)) {
      return;
    }
    this.room.set(room);
    if (this.me()) {
      this.current.remember(room);
    }
    if (room.status !== 'IN_MATCH') {
      this.activeMatchId.set(null);
    } else if (this.me() && this.activeMatchId() === null) {
      void this.findMatch();
    }
  }

  /**
   * The room does not say which match it started. A member of a room in a match is in no other room,
   * so the match in progress of this player is the one of this room.
   */
  private async findMatch(): Promise<void> {
    if (this.findingMatch) {
      return;
    }
    this.findingMatch = true;
    this.activeMatchId.set(
      await firstValueFrom(this.matches.activeMatchId().pipe(catchError(() => of(null)))),
    );
    this.findingMatch = false;
  }

  private async run<T>(request: Observable<T>, done: (result: T) => void): Promise<void> {
    if (this.busy()) {
      return;
    }
    this.busy.set(true);
    this.problem.set(null);
    try {
      done(await firstValueFrom(request));
    } catch (error) {
      this.problem.set(problemOf(error));
      this.refresh.next();
    } finally {
      this.busy.set(false);
    }
  }
}
