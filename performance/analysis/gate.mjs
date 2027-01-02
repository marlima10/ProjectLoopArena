/**
 * Limits a level must respect before the next one is tried. They were set before the measurement. They protect the
 * progression in this environment; they are not goals of the product.
 */
const LIMITS = [
  ['Frames pulados', ({ ticks }) => ticks.skippedFrames, 0],
  ['Frames não recebidos', ({ frames }) => frames.missing, 0],
  ['Atraso do tick, p95 (ms)', ({ ticks }) => ticks.delayMs.p95, 50],
  ['Entrega do frame, p95 (ms)', ({ frames }) => frames.deliveryDelayMs.p95, 150],
  ['Lançamento, p95 (ms)', ({ http }) => http['POST /matches/{id}/shots']?.p95, 150],
  ['CPU do servidor (núcleos)', highest(({ cores }) => cores.server), 1],
  ['Servidor contido (ms/s)', highest(({ throttledMsPerSecond }) => throttledMsPerSecond), 10],
  ['Memória do servidor (MB)', highest(({ serverMemoryMb }) => serverMemoryMb), 1536],
  // Above this the generator would be measuring its own delay.
  ['Atraso do gerador, p99 (ms)', ({ generatorLoopDelayP99Ms }) => generatorLoopDelayP99Ms, 50],
];

function highest(read) {
  return ({ cpu }) => Math.max(...cpu.map(read));
}

/** A number that could not be measured does not pass. */
export function evaluateGate(window) {
  const checks = LIMITS.map(([name, read, limit]) => {
    const value = read(window) ?? null;
    return { name, value, limit, passed: value !== null && value <= limit };
  });
  return { duels: window.duels, passed: checks.every(({ passed }) => passed), checks };
}
