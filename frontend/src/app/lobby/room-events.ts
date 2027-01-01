import { RoomDetail, RoomMember } from './rooms-api';

/** Complete public state of the room after a change (docs/WEBSOCKET.md). It is not stored by the server. */
export interface RoomEvent {
  readonly schemaVersion: number;
  readonly type: 'PLAYER_JOINED' | 'PLAYER_LEFT' | 'READY_CHANGED';
  readonly roomVersion: number;
  readonly payload: {
    readonly status: RoomDetail['status'];
    readonly ownerPlayerId: string;
    readonly members: readonly Omit<RoomMember, 'displayName'>[];
  };
}

/** Durable event of the match, sent here too because the guest does not know the match yet. */
interface MatchStarted {
  readonly schemaVersion: number;
  readonly type: 'MATCH_STARTED';
  readonly matchId: string;
}

/** Null for what this version of the interface does not read. */
export function readRoomMessage(body: unknown): RoomEvent | MatchStarted | null {
  const message = body as Partial<RoomEvent | MatchStarted> | null;
  if (message?.schemaVersion !== 1) {
    return null;
  }
  switch (message.type) {
    case 'PLAYER_JOINED':
    case 'PLAYER_LEFT':
    case 'READY_CHANGED':
    case 'MATCH_STARTED':
      return message as RoomEvent | MatchStarted;
    default:
      return null;
  }
}

/**
 * Room after the event. Null when only a read can tell it: the event does not bring the name of a new player or the
 * invite, which changes with the owner, and a skipped version may be either a late event or a new invite.
 */
export function applyRoomEvent(room: RoomDetail, event: RoomEvent): RoomDetail | null {
  const { status, ownerPlayerId, members } = event.payload;
  if (event.roomVersion !== room.version + 1 || ownerPlayerId !== room.ownerPlayerId) {
    return null;
  }
  const names = new Map(room.members.map(({ playerId, displayName }) => [playerId, displayName]));
  const named = members.flatMap((member) => {
    const displayName = names.get(member.playerId);
    return displayName === undefined ? [] : [{ ...member, displayName }];
  });
  return named.length === members.length
    ? { ...room, status, ownerPlayerId, members: named, version: event.roomVersion }
    : null;
}
