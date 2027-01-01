/** Each worker has its own players, because a player can only be in one room at a time. */
export const WORKERS = 3;

export type Role = 'dono' | 'convidado' | 'terceiro';
const ROLES: readonly Role[] = ['dono', 'convidado', 'terceiro'];

export function usernameOf(role: Role, worker: number): string {
  return `${role}-${String(worker)}`;
}

export function allUsernames(): string[] {
  return Array.from({ length: WORKERS }, (_, worker) =>
    ROLES.map((role) => usernameOf(role, worker)),
  ).flat();
}
