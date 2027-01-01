import { MatchSnapshot, TEAM_NAMES, Team } from './state/match-snapshot';

/** Short text with whose turn it is, announced to screen readers when it changes. */
export function turnMessage(match: MatchSnapshot, myTeam: Team | null): string {
  switch (match.phase) {
    case 'AIMING': {
      if (!match.turnTeam) {
        return 'Aguardando o próximo lançamento';
      }
      const team = TEAM_NAMES[match.turnTeam].toLowerCase();
      return match.turnTeam === myTeam ? `Sua vez, ${team}` : `Vez do adversário, ${team}`;
    }
    case 'SIMULATING':
      return 'Lançamento em andamento';
    case 'ROUND_INTERVAL':
      return `Fim da rodada ${String(match.roundNumber)}`;
    default:
      return 'Partida encerrada';
  }
}

/** Null while the table on screen follows the shot. */
export function simulationMessage(match: MatchSnapshot, framesLate: boolean): string | null {
  switch (match.simulation?.status) {
    case 'RECOVERING':
      return 'O servidor está retomando o lançamento. Aguarde o resultado.';
    case 'FAILED_RECOVERY':
      return 'O servidor não conseguiu retomar este lançamento. A partida está parada.';
    default:
      return framesLate
        ? 'As posições na tela estão atrasadas. Aguarde o resultado oficial.'
        : null;
  }
}

export function resultTitle(match: MatchSnapshot, myTeam: Team | null): string {
  if (!match.winnerTeam) {
    return 'Partida sem vencedor';
  }
  return match.winnerTeam === myTeam
    ? 'Você venceu a partida!'
    : `${TEAM_NAMES[match.winnerTeam]} venceu a partida`;
}

export function resultReason(match: MatchSnapshot): string {
  switch (match.endReason) {
    case 'RESIGNED':
      return 'A partida terminou por desistência.';
    case 'DISCONNECTED':
      return match.winnerTeam
        ? 'Um jogador ficou ausente por tempo demais.'
        : 'Os dois jogadores ficaram ausentes por tempo demais.';
    case 'PHYSICS_FAILURE':
      return 'A simulação falhou duas vezes seguidas no mesmo lançamento.';
    default:
      return '';
  }
}
