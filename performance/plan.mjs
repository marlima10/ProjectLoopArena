/** Two synthetic players per duel. They exist only in the realm of the disposable environment. */
export function usernames(duels) {
  return Array.from({ length: duels }, (_, duel) => [`medida-${duel}-a`, `medida-${duel}-b`]).flat();
}

/** Only the progression goes above this, one level at a time and only while the previous one has room to spare. */
const MAX_DUELS = 10;
/** LOAD-01 of docs/PLANO_TESTES.md. */
const LEVELS = [10, 50, 100];
const WARM_UP = { duels: 10, seconds: 60 };
// The pauses are those of a quick player. The same seed repeats the launches and the pauses of each player.
const COMMON = { seed: 62, settleSeconds: 8, thinkMs: [1500, 4000] };

const PROFILES = {
  /** Checks that everything works. Its numbers mean nothing. */
  quick: { warmUp: { duels: 2, seconds: 10 }, windows: [{ duels: 0, seconds: 5 }, { duels: 2, seconds: 20 }] },
  /** Checks the end of the rounds, the end of a match and the next one, with short pauses. Not a measurement. */
  match: { warmUp: { duels: 1, seconds: 1 }, windows: [{ duels: 2, seconds: 270 }], thinkMs: [100, 300] },
  baseline: {
    warmUp: WARM_UP,
    windows: [
      { duels: 0, seconds: 20 },
      { duels: 2, seconds: 90 },
      { duels: 5, seconds: 90 },
      { duels: 10, seconds: 90 },
    ],
  },
};

export function planFor(profile) {
  const plan = PROFILES[profile];
  if (!plan) {
    throw new Error(`Perfil desconhecido: ${profile}. Use ${Object.keys(PROFILES).join(' ou ')}.`);
  }
  const duels = Math.max(plan.warmUp.duels, ...plan.windows.map((window) => window.duels));
  if (duels > MAX_DUELS) {
    throw new Error(`O limite é de ${MAX_DUELS} duelos simultâneos.`);
  }
  return { duels, ...COMMON, ...plan };
}

/** One plan for each level, each to be run in a new environment, with the warm-up and the window of the baseline. */
export function progressionPlans() {
  return LEVELS.map((duels) => ({ duels, ...COMMON, warmUp: WARM_UP, windows: [{ duels, seconds: 90 }] }));
}
