import { Component, computed, input } from '@angular/core';
import { MatchClock } from './match-clock';
import { MatchSnapshot, TEAMS, TEAM_NAMES } from './state/match-snapshot';

/** Shows the official score exactly as the server sent it. */
@Component({
  selector: 'app-scoreboard',
  imports: [MatchClock],
  templateUrl: './scoreboard.html',
  styleUrl: './scoreboard.css',
})
export class Scoreboard {
  readonly match = input.required<MatchSnapshot>();

  protected readonly teams = computed(() => {
    const match = this.match();
    return TEAMS.map((team) => {
      const left = Math.max(0, match.shotLimitPerTeam - match.shotsUsed[team]);
      return {
        team,
        name: TEAM_NAMES[team],
        player: match.players.find((player) => player.team === team)?.displayName ?? '',
        score: match.score[team],
        left: `${String(left)} ${left === 1 ? 'lançamento restante' : 'lançamentos restantes'}`,
        active: match.phase === 'AIMING' && match.turnTeam === team,
      };
    });
  });
}
