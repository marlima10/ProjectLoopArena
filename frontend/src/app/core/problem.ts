import { HttpErrorResponse } from '@angular/common/http';

/** Error shown to the player. `code` follows docs/API_REST.md, or is null when the server gave no answer. */
export interface Problem {
  readonly status: number;
  readonly code: string | null;
  readonly message: string;
  /** Current room of the player, sent with ALREADY_IN_ROOM. */
  readonly roomId: string | null;
}

const NO_CONNECTION = 'Não foi possível falar com o servidor. Confira sua conexão.';
const SERVER_FAILURE = 'O servidor não conseguiu responder. Tente novamente.';

export function problemOf(error: unknown): Problem {
  if (!(error instanceof HttpErrorResponse)) {
    return { status: 0, code: null, message: NO_CONNECTION, roomId: null };
  }
  const body = (error.error ?? {}) as Record<string, unknown>;
  const code = typeof body['code'] === 'string' ? body['code'] : null;
  const detail = code && typeof body['detail'] === 'string' ? body['detail'] : null;
  return {
    status: error.status,
    code,
    message: detail ?? (error.status === 0 ? NO_CONNECTION : SERVER_FAILURE),
    roomId: typeof body['roomId'] === 'string' ? body['roomId'] : null,
  };
}

/** True when the server may still have processed the request, or may answer if asked again. */
export function isTransient(problem: Problem): boolean {
  return problem.status === 0 || problem.status === 429 || problem.status >= 500;
}
