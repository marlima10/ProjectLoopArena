export interface Invite {
  readonly roomId: string;
  readonly code: string;
}

const FRAGMENT_KEY = 'convite';

/** The code goes in the fragment, which browsers never send to servers, so it stays out of access logs. */
export function inviteLink(invite: Invite): string {
  return `${location.origin}/salas/${invite.roomId}#${FRAGMENT_KEY}=${encodeURIComponent(invite.code)}`;
}

export function inviteCodeFrom(fragment: string | null): string | null {
  return new URLSearchParams(fragment ?? '').get(FRAGMENT_KEY);
}

export function parseInviteLink(text: string): Invite | null {
  const match = /\/salas\/([0-9a-f-]{36})#(\S+)$/i.exec(text.trim());
  const code = inviteCodeFrom(match?.[2] ?? null);
  return match && code ? { roomId: match[1], code } : null;
}
