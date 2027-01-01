import { MATCH_ID, matchOf } from '../../testing/fixtures';
import { DurableEvent, MatchFrame } from './match-events';
import { Disc, MatchSnapshot } from './match-snapshot';
import { MatchSync } from './match-sync';

const SHOT = 'shot-1';
const DISC: Disc = { id: 'd1', team: 'RED', xMm: 100, yMm: 200, angleDeg: 0 };

function event(
  eventSeq: number,
  stateVersion: number,
  type: DurableEvent['type'] | 'ADDED_LATER',
  payload: object,
): DurableEvent {
  const serverTime = '2026-12-30T14:00:10Z';
  return {
    schemaVersion: 1,
    type,
    matchId: MATCH_ID,
    eventSeq,
    stateVersion,
    serverTime,
    payload,
  } as DurableEvent;
}

const shotStarted = event(8, 5, 'SHOT_STARTED', { shotId: SHOT, team: 'RED', attempt: 2 });
const settled = event(9, 6, 'SHOT_SETTLED', {
  shotId: SHOT,
  discs: [DISC],
  score: { RED: 8, BLUE: 3 },
});
const blueTurn = event(10, 6, 'TURN_STARTED', {
  team: 'BLUE',
  deadlineAt: '2026-12-30T14:00:55Z',
  shotLimitPerTeam: 8,
});

function frame(frameSeq: number, changes: Partial<MatchFrame> = {}): MatchFrame {
  return { shotId: SHOT, stateVersion: 5, frameSeq, tick: frameSeq * 9, discs: [DISC], ...changes };
}

describe('MatchSync', () => {
  let sync: MatchSync;
  let state: MatchSnapshot | null;
  let frames: number[];

  beforeEach(() => {
    sync = new MatchSync();
    state = null;
    frames = [];
  });

  function snapshot(changes: Partial<MatchSnapshot> = {}): void {
    record(sync.acceptSnapshot(matchOf(changes)));
  }

  function receive(...messages: (DurableEvent | MatchFrame)[]): void {
    messages.forEach((message) =>
      record('type' in message ? sync.acceptEvent(message) : sync.acceptFrame(message)),
    );
  }

  function record(change: ReturnType<MatchSync['acceptEvent']>): void {
    state = change.snapshot ?? state;
    frames.push(...change.frames.map(({ frameSeq }) => frameSeq));
  }

  it('follows a shot by its events, with the values of the server', () => {
    snapshot({ discs: [DISC] });
    receive(shotStarted);
    expect(state).toMatchObject({
      phase: 'SIMULATING',
      shotId: SHOT,
      deadlineAt: null,
      discs: null,
      shotsUsed: { RED: 2, BLUE: 1 },
      score: { RED: 5, BLUE: 3 },
      simulation: { status: 'RUNNING', checkpoint: { discs: [DISC] } },
    });

    receive(settled, blueTurn);
    expect(state).toMatchObject({
      phase: 'AIMING',
      turnTeam: 'BLUE',
      shotId: null,
      simulation: null,
      stateVersion: 6,
      lastEventSeq: 10,
      score: { RED: 8, BLUE: 3 },
      discs: [DISC],
      deadlineAt: '2026-12-30T14:00:55Z',
    });
  });

  it('gives the attempt back after a voided shot', () => {
    snapshot();
    receive(
      shotStarted,
      event(9, 6, 'SHOT_VOIDED', { shotId: SHOT, team: 'RED', attempt: 2, discs: [DISC] }),
    );

    expect(state).toMatchObject({ shotsUsed: { RED: 1, BLUE: 1 }, discs: [DISC], shotId: null });
  });

  it('follows a lost turn, the tie-break, the interval and the next round', () => {
    snapshot();
    receive(
      event(8, 5, 'TURN_EXPIRED', { team: 'RED', attempt: 8, reason: 'TIMEOUT' }),
      event(9, 5, 'TIE_BREAK_STARTED', { extraPair: 1, shotLimitPerTeam: 9, starterTeam: 'RED' }),
    );
    expect(state).toMatchObject({
      turnTeam: null,
      deadlineAt: null,
      shotsUsed: { RED: 8, BLUE: 1 },
      shotLimitPerTeam: 9,
    });

    receive(
      event(10, 6, 'ROUND_FINISHED', {
        winnerTeam: 'RED',
        score: { RED: 9, BLUE: 3 },
        roundWins: { RED: 1, BLUE: 1 },
        intervalEndsAt: '2026-12-30T14:02:00Z',
      }),
      event(11, 7, 'ROUND_READY_CHANGED', {
        roundNumber: 1,
        roundReady: { RED: true, BLUE: false },
      }),
    );
    expect(state).toMatchObject({
      phase: 'ROUND_INTERVAL',
      score: { RED: 9, BLUE: 3 },
      roundWins: { RED: 1, BLUE: 1 },
      roundReady: { RED: true, BLUE: false },
      deadlineAt: '2026-12-30T14:02:00Z',
    });

    receive(event(12, 8, 'ROUND_STARTED', { number: 2, redSide: 'RIGHT', starterTeam: 'BLUE' }));
    expect(state).toMatchObject({
      roundNumber: 2,
      redSide: 'RIGHT',
      turnTeam: null,
      roundReady: null,
      score: { RED: 0, BLUE: 0 },
      shotsUsed: { RED: 0, BLUE: 0 },
      discs: [],
    });
  });

  it.each([
    ['ROUNDS_WON', 'FINISHED'],
    ['DISCONNECTED', 'ABANDONED'],
  ] as const)('ends the match by %s', (endReason, phase) => {
    snapshot();
    receive(
      event(8, 5, 'MATCH_FINISHED', {
        winnerTeam: 'RED',
        endReason,
        roundWins: { RED: 3, BLUE: 1 },
      }),
    );

    expect(state).toMatchObject({ phase, endReason, winnerTeam: 'RED', deadlineAt: null });
  });

  it('keeps what arrives before the first snapshot and applies only what is newer', () => {
    receive(shotStarted, frame(1), settled, blueTurn);
    expect(state).toBeNull();

    snapshot({ stateVersion: 5, lastEventSeq: 8, phase: 'SIMULATING', shotId: SHOT, discs: null });

    expect(state).toMatchObject({ lastEventSeq: 10, turnTeam: 'BLUE', score: { RED: 8 } });
    expect(sync.gap).toBeNull();
  });

  it('applies events in order even when they arrive swapped or repeated', () => {
    snapshot();
    receive(settled, blueTurn);
    expect(sync.gap).toBe('events');
    expect(sync.cursor).toBe(7);

    receive(shotStarted, settled);
    expect(sync.gap).toBeNull();
    expect(state).toMatchObject({ lastEventSeq: 10, turnTeam: 'BLUE' });
  });

  it('waits for a snapshot when an event is missing or unknown', () => {
    snapshot();
    receive(event(8, 5, 'ADDED_LATER', {}), blueTurn);
    expect(sync.gap).toBe('snapshot');
    expect(state?.lastEventSeq).toBe(7);

    snapshot({ lastEventSeq: 10, stateVersion: 6, turnTeam: 'BLUE' });
    expect(sync.gap).toBeNull();
  });

  it('fills a gap with the stored events, page by page', () => {
    snapshot();
    receive(blueTurn);
    record(sync.acceptPage({ items: [shotStarted], lastEventSeq: 10 }));
    expect(state).toMatchObject({ lastEventSeq: 8, phase: 'SIMULATING' });
    expect(sync.gap).toBe('events');

    record(sync.acceptPage({ items: [settled, blueTurn], lastEventSeq: 10 }));
    expect(state).toMatchObject({ lastEventSeq: 10, turnTeam: 'BLUE' });
    expect(sync.gap).toBeNull();
  });

  it('remembers that the server has events this tab never received', () => {
    snapshot();
    record(sync.acceptPage({ items: [shotStarted], lastEventSeq: 9 }));

    expect(sync.gap).toBe('events');
  });

  it.each([
    ['older', 3],
    ['more than one step ahead', 6],
  ])('needs a snapshot when the next event has a version %s', (_case, stateVersion) => {
    snapshot();
    receive({ ...shotStarted, stateVersion });

    expect(state?.lastEventSeq).toBe(7);
    expect(sync.gap).toBe('snapshot');
  });

  it('limits what it keeps, and then only a snapshot tells the state', () => {
    snapshot();
    for (let eventSeq = 9; eventSeq <= 1_000; eventSeq++) {
      receive(event(eventSeq, 5, 'ROUND_READY_CHANGED', { roundReady: null }));
    }
    expect(sync.gap).toBe('snapshot');

    snapshot({ lastEventSeq: 1_000, stateVersion: 5 });
    expect(sync.gap).toBeNull();
  });

  it('does not count repeated events as a larger gap', () => {
    snapshot();
    receive(...Array.from({ length: 500 }, () => settled));
    expect(sync.gap).toBe('events');

    receive(shotStarted);
    expect(state?.lastEventSeq).toBe(9);
    expect(sync.gap).toBeNull();
  });

  it('never returns to a snapshot older than the events', () => {
    snapshot();
    receive(shotStarted, settled, blueTurn);
    snapshot({ lastEventSeq: 8, stateVersion: 5, phase: 'SIMULATING' });

    expect(state).toMatchObject({ lastEventSeq: 10, phase: 'AIMING' });
  });

  it('accepts only newer frames of the current shot', () => {
    snapshot();
    receive(shotStarted, frame(1), frame(3), frame(3), frame(2), frame(4, { shotId: 'other' }));
    receive(frame(5, { stateVersion: 4 }), frame(6));
    expect(frames).toEqual([1, 3, 6]);

    receive(settled, frame(7));
    expect(frames).toEqual([1, 3, 6]);
  });

  it('starts from the frame of the snapshot and keeps the newer ones that came first', () => {
    receive(frame(3), frame(4), frame(5));
    snapshot({
      stateVersion: 5,
      lastEventSeq: 8,
      phase: 'SIMULATING',
      shotId: SHOT,
      frameSeq: 4,
      discs: [DISC],
    });

    expect(frames).toEqual([4, 5]);
  });

  it('expects frames only while a shot can still send them', () => {
    snapshot();
    expect(sync.expectedFrame).toBeNull();

    receive(shotStarted);
    const first = sync.expectedFrame;
    expect(first).not.toBeNull();
    receive(frame(1));
    expect(sync.expectedFrame).not.toBe(first);

    snapshot({
      stateVersion: 5,
      lastEventSeq: 8,
      shotId: SHOT,
      discs: null,
      simulation: { status: 'FAILED_RECOVERY', checkpoint: { discs: [] } },
    });
    expect(sync.expectedFrame).toBeNull();
  });
});
