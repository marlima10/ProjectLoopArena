export interface CleanupStep {
  readonly name: string;
  readonly run: () => Promise<unknown>;
}

/** Runs every step in order, even after a failure, and only then reports the ones that failed. */
export async function runCleanup(steps: readonly CleanupStep[]): Promise<void> {
  const failures: string[] = [];
  for (const { name, run } of steps) {
    try {
      await run();
    } catch (error) {
      failures.push(`${name}: ${withoutSecrets(String(error))}`);
    }
  }
  if (failures.length > 0) {
    throw new Error(`A limpeza do ambiente falhou em parte.\n${failures.join('\n')}`);
  }
}

const SECRET_FIELD =
  /((?:code|state|session_state|session_code|token|nonce|password|secret|cookie|invite_?code|convite|session(?:id)?)["']?\s*[=:]\s*["']?)[^\s&"',;]+/gi;

/** Evidence of a failure must not carry what signs someone in. */
export function withoutSecrets(text: string): string {
  return text.replace(SECRET_FIELD, '$1[removido]');
}
