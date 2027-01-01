/** Match shapes of docs/openapi.json. Distances in mm, angles in degrees, instants in ISO-8601 UTC. */
export type Team = 'RED' | 'BLUE';
export type Side = 'LEFT' | 'RIGHT';
export type MatchPhase = 'AIMING' | 'SIMULATING' | 'ROUND_INTERVAL' | 'FINISHED' | 'ABANDONED';
export type EndReason = 'ROUNDS_WON' | 'PHYSICS_FAILURE' | 'RESIGNED' | 'DISCONNECTED';
export type PerTeam<T> = Readonly<Record<Team, T>>;

export interface Disc {
  readonly id: string;
  readonly team: Team;
  readonly xMm: number;
  readonly yMm: number;
  readonly angleDeg: number;
}

export interface MatchPlayer {
  readonly playerId: string;
  readonly displayName: string;
  readonly team: Team;
}

export interface MatchSnapshot {
  readonly matchId: string;
  readonly stateVersion: number;
  readonly lastEventSeq: number;
  /** Shot being simulated and its latest frame, whose positions are in `discs`. */
  readonly shotId: string | null;
  readonly frameSeq: number | null;
  readonly phase: MatchPhase;
  readonly roundNumber: number;
  readonly turnTeam: Team | null;
  readonly redSide: Side;
  readonly shotsUsed: PerTeam<number>;
  readonly shotLimitPerTeam: number;
  readonly score: PerTeam<number>;
  readonly roundWins: PerTeam<number>;
  readonly roundReady: PerTeam<boolean> | null;
  readonly serverTime: string;
  readonly deadlineAt: string | null;
  readonly winnerTeam: Team | null;
  readonly endReason: EndReason | null;
  readonly simulation: {
    readonly status: 'RUNNING' | 'RECOVERING' | 'FAILED_RECOVERY';
    /** Table the shot started from. These are not the current positions. */
    readonly checkpoint: { readonly discs: readonly Disc[] };
  } | null;
  /** Null while simulating without a frame: nobody knows the current positions. */
  readonly discs: readonly Disc[] | null;
  readonly players: readonly MatchPlayer[];
}

export const TEAMS: readonly Team[] = ['RED', 'BLUE'];
export const TEAM_NAMES: PerTeam<string> = { RED: 'Vermelho', BLUE: 'Azul' };

export function sideOf(team: Team, redSide: Side): Side {
  if (team === 'RED') {
    return redSide;
  }
  return redSide === 'LEFT' ? 'RIGHT' : 'LEFT';
}

export function isOver(phase: MatchPhase): boolean {
  return phase === 'FINISHED' || phase === 'ABANDONED';
}
