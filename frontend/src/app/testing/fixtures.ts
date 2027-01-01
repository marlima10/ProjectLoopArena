import { MatchSnapshot } from '../game/state/match-snapshot';
import { RoomDetail } from '../lobby/rooms-api';

export const ME = { playerId: 'player-me', displayName: 'Marcelo', roles: ['PLAYER'] };
export const RIVAL = { playerId: 'player-rival', displayName: 'Bia' };
export const ROOM_ID = '5d0f2c7e-6a43-4a55-9a53-0d1f6d1c2b11';
export const MATCH_ID = 'd85a8f71-56c5-4ae9-9f0a-d2e53f28de34';

export function roomOf(changes: Partial<RoomDetail> = {}): RoomDetail {
  return {
    id: ROOM_ID,
    name: 'Sala do Marcelo',
    visibility: 'PUBLIC',
    status: 'OPEN',
    ownerPlayerId: ME.playerId,
    version: 1,
    members: [{ playerId: ME.playerId, displayName: ME.displayName, seat: 1, ready: false }],
    ...changes,
  };
}

/** Turn of this player, who plays red on the left. */
export function matchOf(changes: Partial<MatchSnapshot> = {}): MatchSnapshot {
  return {
    matchId: MATCH_ID,
    stateVersion: 4,
    lastEventSeq: 7,
    shotId: null,
    frameSeq: null,
    phase: 'AIMING',
    roundNumber: 1,
    turnTeam: 'RED',
    redSide: 'LEFT',
    shotsUsed: { RED: 1, BLUE: 1 },
    shotLimitPerTeam: 8,
    score: { RED: 5, BLUE: 3 },
    roundWins: { RED: 0, BLUE: 1 },
    roundReady: null,
    serverTime: '2026-12-30T14:00:00Z',
    deadlineAt: '2026-12-30T14:00:45Z',
    winnerTeam: null,
    endReason: null,
    simulation: null,
    discs: [],
    players: [
      { playerId: ME.playerId, displayName: ME.displayName, team: 'RED' },
      { playerId: RIVAL.playerId, displayName: RIVAL.displayName, team: 'BLUE' },
    ],
    ...changes,
  };
}
