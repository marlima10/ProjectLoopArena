import { Disc, EndReason, MatchSnapshot, PerTeam, Side, Team } from './match-snapshot';

/** Messages of docs/WEBSOCKET.md. The server validated them; here only the kind of message is checked. */
interface Envelope<T extends string, P> {
  readonly schemaVersion: number;
  readonly type: T;
  readonly matchId: string;
  readonly serverTime: string;
  readonly payload: P;
}

interface Durable<T extends string, P> extends Envelope<T, P> {
  readonly eventSeq: number;
  readonly stateVersion: number;
}

interface Attempt {
  readonly team: Team;
  readonly attempt: number;
}

export type DurableEvent =
  | Durable<'MATCH_STARTED', unknown>
  | Durable<
      'ROUND_STARTED',
      { readonly number: number; readonly redSide: Side; readonly starterTeam: Team }
    >
  | Durable<
      'TURN_STARTED',
      { readonly team: Team; readonly deadlineAt: string; readonly shotLimitPerTeam: number }
    >
  | Durable<'SHOT_STARTED', Attempt & { readonly shotId: string }>
  | Durable<
      'SHOT_SETTLED',
      { readonly shotId: string; readonly discs: readonly Disc[]; readonly score: PerTeam<number> }
    >
  | Durable<'SHOT_VOIDED', Attempt & { readonly shotId: string; readonly discs: readonly Disc[] }>
  | Durable<'TURN_EXPIRED', Attempt>
  | Durable<'TIE_BREAK_STARTED', { readonly shotLimitPerTeam: number }>
  | Durable<
      'ROUND_FINISHED',
      {
        readonly score: PerTeam<number>;
        readonly roundWins: PerTeam<number>;
        readonly intervalEndsAt: string | null;
      }
    >
  | Durable<'ROUND_READY_CHANGED', { readonly roundReady: PerTeam<boolean> }>
  | Durable<
      'MATCH_FINISHED',
      {
        readonly winnerTeam: Team | null;
        readonly endReason: EndReason;
        readonly roundWins: PerTeam<number>;
      }
    >;

/** Not stored and without `eventSeq`: it never moves the cursor of the durable events. */
export type MatchNotice =
  | Envelope<'PLAYER_DISCONNECTED', { readonly playerId: string; readonly graceDeadlineAt: string }>
  | Envelope<'PLAYER_RECONNECTED', { readonly playerId: string }>
  | Envelope<'MATCH_RECOVERING', { readonly shotId: string }>;

/** Complete table at one tick of a shot. */
export interface MatchFrame {
  readonly shotId: string;
  readonly stateVersion: number;
  readonly frameSeq: number;
  readonly tick: number;
  readonly discs: readonly Disc[];
}

interface ReceivedFrame extends MatchFrame {
  readonly serverTime: string;
}

const SCHEMA_VERSION = 1;

export function isDurable(message: DurableEvent | MatchNotice): message is DurableEvent {
  return 'eventSeq' in message;
}

/** Null for what this version of the interface does not read; then only a snapshot tells the state. */
export function readMatchMessage(body: unknown): DurableEvent | MatchNotice | null {
  const message = body as Partial<DurableEvent | MatchNotice> | null;
  return message?.schemaVersion === SCHEMA_VERSION ? (message as DurableEvent | MatchNotice) : null;
}

export function readFrame(body: unknown): ReceivedFrame | null {
  const frame = body as Partial<ReceivedFrame & Envelope<string, never>> | null;
  return frame?.schemaVersion === SCHEMA_VERSION && frame.type === 'GAME_STATE_UPDATED'
    ? (frame as ReceivedFrame)
    : null;
}

/**
 * State after the event, made only of values the server sent. Null when the event does not say enough, as with a type
 * added later. The events of one change arrive one by one, so the state between two of them is never a turn.
 */
export function applyEvent(match: MatchSnapshot, event: DurableEvent): MatchSnapshot | null {
  const change = changeOf(match, event);
  return (
    change && {
      ...match,
      ...change,
      stateVersion: event.stateVersion,
      lastEventSeq: event.eventSeq,
      serverTime: event.serverTime,
    }
  );
}

const NO_SHOT = { shotId: null, frameSeq: null, simulation: null } as const;
const NONE = { RED: 0, BLUE: 0 };

function changeOf(match: MatchSnapshot, event: DurableEvent): Partial<MatchSnapshot> | null {
  switch (event.type) {
    case 'ROUND_STARTED':
      // A round starts on an empty table. The turn and its deadline come in the next event.
      return {
        ...NO_SHOT,
        phase: 'AIMING',
        roundNumber: event.payload.number,
        redSide: event.payload.redSide,
        turnTeam: null,
        deadlineAt: null,
        roundReady: null,
        shotsUsed: NONE,
        score: NONE,
        discs: [],
      };
    case 'TURN_STARTED':
      return {
        ...NO_SHOT,
        phase: 'AIMING',
        turnTeam: event.payload.team,
        deadlineAt: event.payload.deadlineAt,
        shotLimitPerTeam: event.payload.shotLimitPerTeam,
      };
    case 'SHOT_STARTED':
      return {
        phase: 'SIMULATING',
        shotId: event.payload.shotId,
        frameSeq: null,
        deadlineAt: null,
        shotsUsed: { ...match.shotsUsed, [event.payload.team]: event.payload.attempt },
        discs: null,
        // The launched disc is not in the event; it appears with the first frame.
        simulation: { status: 'RUNNING', checkpoint: { discs: match.discs ?? [] } },
      };
    case 'SHOT_SETTLED':
      return { ...NO_SHOT, discs: event.payload.discs, score: event.payload.score };
    case 'SHOT_VOIDED':
      return {
        ...NO_SHOT,
        discs: event.payload.discs,
        // The attempt was given back.
        shotsUsed: { ...match.shotsUsed, [event.payload.team]: event.payload.attempt - 1 },
      };
    case 'TURN_EXPIRED':
      return {
        turnTeam: null,
        deadlineAt: null,
        shotsUsed: { ...match.shotsUsed, [event.payload.team]: event.payload.attempt },
      };
    case 'TIE_BREAK_STARTED':
      return { shotLimitPerTeam: event.payload.shotLimitPerTeam };
    case 'ROUND_FINISHED':
      return {
        phase: 'ROUND_INTERVAL',
        turnTeam: null,
        score: event.payload.score,
        roundWins: event.payload.roundWins,
        roundReady: { RED: false, BLUE: false },
        deadlineAt: event.payload.intervalEndsAt,
      };
    case 'ROUND_READY_CHANGED':
      return { roundReady: event.payload.roundReady };
    case 'MATCH_FINISHED':
      return {
        ...NO_SHOT,
        phase: event.payload.endReason === 'ROUNDS_WON' ? 'FINISHED' : 'ABANDONED',
        winnerTeam: event.payload.winnerTeam,
        endReason: event.payload.endReason,
        roundWins: event.payload.roundWins,
        roundReady: null,
        deadlineAt: null,
      };
    default:
      return null;
  }
}
