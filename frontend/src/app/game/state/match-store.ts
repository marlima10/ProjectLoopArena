import { Injectable, computed, inject, linkedSignal, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Observable, Subject, firstValueFrom, switchMap, tap, timeout } from 'rxjs';
import { Session } from '../../auth/session';
import { Problem, isTransient, problemOf } from '../../core/problem';
import { RESPONSE_LIMIT_MS } from '../../core/reading';
import { LaunchIntent, NEUTRAL_INTENT, launchPosition, looksOccupied } from './launch-intent';
import { MatchApi, MatchProgress, ShotCommand } from './match-api';
import { Absence, MatchFeed, MatchUpdate } from './match-feed';
import { MatchSnapshot, sideOf } from './match-snapshot';
import { ShotPlayback } from './shot-playback';

export interface Notice {
  readonly text: string;
  readonly failed: boolean;
}

/**
 * A command stays here, unchanged, until the official state moves past the version it was made for: the server took
 * it, or the turn ended and it can no longer be accepted.
 */
interface SentShot {
  readonly command: ShotCommand;
  readonly status: 'sending' | 'accepted' | 'unanswered';
}

/** Official match state plus what the player is preparing. It never calculates score, turn or result. */
@Injectable()
export class MatchStore {
  private readonly api = inject(MatchApi);
  private readonly feed = inject(MatchFeed);
  private readonly session = inject(Session);
  private readonly matchIds = new Subject<string>();
  private readonly refresh = new Subject<void>();

  private readonly current = signal<MatchSnapshot | null>(null);
  private readonly feedProblem = signal<Problem | null>(null);
  private readonly currentNotice = signal<Notice | null>(null);
  private readonly sentShot = signal<SentShot | null>(null);
  private readonly waiting = signal(false);
  private readonly currentPlayback = signal<ShotPlayback | null>(null);
  private readonly late = signal(false);
  private readonly reading = signal(false);
  private readonly absence = signal<Absence | null>(null);

  readonly snapshot = this.current.asReadonly();
  /** Why the state on screen may be old, or why there is none. */
  readonly problem = this.feedProblem.asReadonly();
  readonly notice = this.currentNotice.asReadonly();
  /** A round-ready or resign request is on its way. */
  readonly busy = this.waiting.asReadonly();
  /** Movement of the shot in progress. Its positions change on the canvas, without going through signals. */
  readonly playback = this.currentPlayback.asReadonly();
  /** The shot is running, but the positions on screen stopped following it. */
  readonly framesLate = this.late.asReadonly();
  /** The official state is being read again after a new connection or a missing event. */
  readonly syncing = this.reading.asReadonly();
  /** The opponent is without a connection. */
  readonly absent = computed(() => {
    const absence = this.absence();
    const player = this.current()?.players.find(({ playerId }) => playerId === absence?.playerId);
    return absence && player && player !== this.me()
      ? { displayName: player.displayName, graceDeadlineAt: absence.graceDeadlineAt }
      : null;
  });
  readonly shotStatus = computed(() => this.sentShot()?.status ?? null);

  readonly me = computed(
    () =>
      this.current()?.players.find(({ playerId }) => playerId === this.session.playerId()) ?? null,
  );
  readonly myTurn = computed(() => {
    const snapshot = this.current();
    return snapshot?.phase === 'AIMING' && snapshot.turnTeam === this.me()?.team;
  });
  /** Identifies the turn: every new one, even after a voided shot, has its own deadline. */
  private readonly turn = computed(() => {
    const snapshot = this.current();
    return snapshot && this.myTurn()
      ? `${snapshot.matchId} ${snapshot.deadlineAt ?? snapshot.stateVersion.toString()}`
      : null;
  });
  readonly intent = linkedSignal<string | null, LaunchIntent>({
    source: this.turn,
    computation: () => NEUTRAL_INTENT,
  });
  readonly canAim = computed(() => this.myTurn() && this.sentShot() === null);
  readonly canLaunch = computed(
    () => this.myTurn() && (this.sentShot() === null || this.shotStatus() === 'unanswered'),
  );
  readonly occupied = computed(() => {
    const snapshot = this.current();
    const me = this.me();
    return (
      !!snapshot?.discs &&
      !!me &&
      looksOccupied(this.intent(), sideOf(me.team, snapshot.redSide), snapshot.discs)
    );
  });

  constructor() {
    this.matchIds
      .pipe(
        tap(() => this.reset()),
        switchMap((matchId) => this.feed.watch(matchId, this.refresh)),
        takeUntilDestroyed(),
      )
      .subscribe((update) => this.receive(update));
  }

  follow(matchId: string): void {
    this.matchIds.next(matchId);
  }

  aim(change: Partial<LaunchIntent>): void {
    if (this.canAim()) {
      this.intent.update((intent) => ({ ...intent, ...change }));
    }
  }

  /**
   * Sends the intent, always by an action of the player. After a lost answer, sends the same command again, which the
   * server runs only once.
   */
  async launch(): Promise<void> {
    const snapshot = this.current();
    const command = this.sentShot()?.command ?? this.newCommand();
    if (!snapshot || !command || !this.canLaunch()) {
      return;
    }
    this.currentNotice.set(null);
    this.sentShot.set({ command, status: 'sending' });
    try {
      await firstValueFrom(
        this.api.launch(snapshot.matchId, command).pipe(timeout(RESPONSE_LIMIT_MS)),
      );
      this.settle(command, 'accepted');
    } catch (error) {
      this.receiveFailure(command, problemOf(error));
    }
    this.refresh.next();
  }

  async readyForNextRound(): Promise<void> {
    const snapshot = this.current();
    if (snapshot) {
      await this.run(this.api.readyForNextRound(snapshot.matchId, snapshot.roundNumber));
    }
  }

  async resign(): Promise<void> {
    const snapshot = this.current();
    if (!snapshot) {
      return;
    }
    const progress = await this.run(this.api.resign(snapshot.matchId));
    if (progress?.phase === 'SIMULATING') {
      this.currentNotice.set({
        text: 'Desistência registrada. Ela vale quando o lançamento terminar.',
        failed: false,
      });
    }
  }

  private async run(request: Observable<MatchProgress>): Promise<MatchProgress | null> {
    if (this.waiting()) {
      return null;
    }
    this.waiting.set(true);
    this.currentNotice.set(null);
    try {
      return await firstValueFrom(request);
    } catch (error) {
      this.fail(problemOf(error).message);
      return null;
    } finally {
      this.waiting.set(false);
      this.refresh.next();
    }
  }

  private receive(update: MatchUpdate): void {
    if ('value' in update) {
      this.show(update.value);
    } else if ('problem' in update) {
      this.feedProblem.set(update.problem);
    } else if ('frame' in update) {
      this.currentPlayback()?.add(update.frame, performance.now());
      if (update.live) {
        this.late.set(false);
      }
    } else if ('framesLate' in update) {
      this.late.set(true);
    } else if ('syncing' in update) {
      this.reading.set(update.syncing);
    } else if ('absent' in update) {
      this.absence.set(update.absent);
    } else if (update.present === null || update.present === this.absence()?.playerId) {
      this.absence.set(null);
    }
  }

  /** The feed never goes back to an older state. */
  private show(next: MatchSnapshot): void {
    this.feedProblem.set(null);
    if (next.shotId !== (this.currentPlayback()?.shotId ?? null)) {
      this.currentPlayback.set(next.shotId === null ? null : new ShotPlayback(next.shotId));
      this.late.set(false);
    }
    const previousTurn = this.turn();
    this.current.set(next);
    const sent = this.sentShot();
    if (sent && next.stateVersion > sent.command.expectedStateVersion) {
      this.sentShot.set(null);
      // The official state now shows what happened to an unanswered shot.
      if (sent.status === 'unanswered') {
        this.currentNotice.set(null);
      }
    }
    if (this.turn() !== null && this.turn() !== previousTurn) {
      this.currentNotice.set(null);
    }
  }

  private receiveFailure(command: ShotCommand, problem: Problem): void {
    if (this.sentShot()?.command.commandId !== command.commandId) {
      // The official state moved on before this answer came, and it is what counts.
      return;
    }
    if (isRefusal(problem)) {
      this.settle(command, null);
      this.fail(problem.message);
    } else {
      this.settle(command, 'unanswered');
      this.fail(
        'O servidor não confirmou o lançamento. Envie novamente: ele não será contado duas vezes.',
      );
    }
  }

  /** The state may have moved on while the request was answered; then there is nothing left to follow. */
  private settle(command: ShotCommand, status: SentShot['status'] | null): void {
    this.sentShot.update((sent) =>
      sent?.command.commandId === command.commandId ? status && { command, status } : sent,
    );
  }

  private newCommand(): ShotCommand | null {
    const snapshot = this.current();
    const me = this.me();
    if (!snapshot || !me) {
      return null;
    }
    const intent = this.intent();
    return {
      commandId: crypto.randomUUID(),
      expectedStateVersion: snapshot.stateVersion,
      position: launchPosition(intent, sideOf(me.team, snapshot.redSide)),
      angleDeg: intent.angleDeg,
      powerPct: intent.powerPct,
      spinDegPerSec: intent.spinDegPerSec,
    };
  }

  private fail(text: string): void {
    this.currentNotice.set({ text, failed: true });
  }

  private reset(): void {
    this.current.set(null);
    this.feedProblem.set(null);
    this.currentNotice.set(null);
    this.sentShot.set(null);
    this.currentPlayback.set(null);
    this.late.set(false);
    this.reading.set(false);
    this.absence.set(null);
  }
}

/**
 * The server looks for a repeated command before it checks the rules, so a refusal by them means it was never
 * accepted. A missing session or CSRF token stops the request earlier and says nothing about the command.
 */
function isRefusal(problem: Problem): boolean {
  return !isTransient(problem) && problem.status !== 401 && problem.status !== 403;
}
