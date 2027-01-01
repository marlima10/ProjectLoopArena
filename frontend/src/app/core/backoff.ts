const FIRST_LIMIT_MS = 1_000;
const LONGEST_LIMIT_MS = 30_000;

/**
 * Wait before trying again after `failures` earlier waits (docs/WEBSOCKET.md): it doubles up to 30 s. The random
 * half keeps the players from coming back all at once when the server restarts.
 */
export function retryDelayMs(failures: number): number {
  const limit = Math.min(LONGEST_LIMIT_MS, FIRST_LIMIT_MS * 2 ** failures);
  return (limit * (1 + Math.random())) / 2;
}
