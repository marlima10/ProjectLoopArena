import { Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import { isTransient } from '../core/problem';
import { RealtimeStatusLine } from '../core/realtime-status';
import { CurrentRoom } from '../lobby/current-room';
import { Board } from './board/board';
import { BoardScene } from './board/board-painter';
import { LaunchControls } from './controls/launch-controls';
import { MatchClock } from './match-clock';
import { resultReason, resultTitle, simulationMessage, turnMessage } from './match-messages';
import { Scoreboard } from './scoreboard';
import { AIM_LINE_MM } from './state/launch-intent';
import { MatchStore } from './state/match-store';
import { TEAM_NAMES, isOver } from './state/match-snapshot';

@Component({
  selector: 'app-match-page',
  imports: [RouterLink, Board, LaunchControls, MatchClock, RealtimeStatusLine, Scoreboard],
  providers: [MatchStore],
  templateUrl: './match-page.html',
  styleUrl: './match-page.css',
})
export class MatchPage {
  /** From the route. */
  readonly matchId = input.required<string>();

  protected readonly store = inject(MatchStore);
  private readonly room = inject(CurrentRoom);
  private readonly aimLineMm = inject(AIM_LINE_MM);

  protected readonly match = this.store.snapshot;
  protected readonly teamNames = TEAM_NAMES;
  protected readonly confirmingResignation = signal(false);
  protected readonly offline = computed(() => {
    const problem = this.store.problem();
    return problem !== null && isTransient(problem);
  });
  protected readonly over = computed(() => {
    const match = this.match();
    return match !== null && isOver(match.phase);
  });
  protected readonly exit = computed(() => {
    const roomId = this.room.id();
    return roomId
      ? { link: ['/salas', roomId], label: 'Voltar para a sala' }
      : { link: ['/salas'], label: 'Ver salas' };
  });
  protected readonly texts = computed(() => {
    const match = this.match();
    const team = this.store.me()?.team ?? null;
    return match
      ? {
          turn: turnMessage(match, team),
          simulation: simulationMessage(match, this.store.framesLate()),
          result: resultTitle(match, team),
          reason: resultReason(match),
        }
      : null;
  });
  protected readonly ready = computed(() => {
    const team = this.store.me()?.team;
    return !!team && !!this.match()?.roundReady?.[team];
  });
  protected readonly scene = computed<BoardScene | null>(() => {
    const match = this.match();
    if (!match) {
      return null;
    }
    const team = this.store.me()?.team;
    return {
      redSide: match.redSide,
      // Without a frame, the table is the one the shot started from, until the movement replaces it.
      discs: match.discs ?? match.simulation?.checkpoint.discs ?? [],
      motion: this.store.playback(),
      aim:
        team && this.store.canAim()
          ? {
              team,
              intent: this.store.intent(),
              occupied: this.store.occupied(),
              lineMm: this.aimLineMm,
            }
          : null,
    };
  });

  constructor() {
    effect(() => {
      const matchId = this.matchId();
      untracked(() => this.store.follow(matchId));
    });
  }

  protected resign(): void {
    this.confirmingResignation.set(false);
    void this.store.resign();
  }
}
