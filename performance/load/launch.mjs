/** Small seeded generator (mulberry32), so that an execution can be repeated. */
export function seededRandom(seed) {
  let state = seed >>> 0;
  return () => {
    state = (state + 0x6d2b79f5) >>> 0;
    let mixed = Math.imul(state ^ (state >>> 15), state | 1);
    mixed ^= mixed + Math.imul(mixed ^ (mixed >>> 7), mixed | 61);
    return ((mixed ^ (mixed >>> 14)) >>> 0) / 2 ** 32;
  };
}

export function between(random, low, high) {
  return low + random() * (high - low);
}

const TABLE_WIDTH_MM = 2540;
const EDGE_MM = 125;
/** Two radii and a margin larger than the clearance the rules ask for. */
const FREE_MM = 80;
const ATTEMPTS = 200;

/** An ordinary launch towards the target, in a free place of the launch zone. The server still validates it. */
export function chooseLaunch(random, side, discs) {
  const xMm = side === 'LEFT' ? EDGE_MM : TABLE_WIDTH_MM - EDGE_MM;
  for (let attempt = 0; attempt < ATTEMPTS; attempt++) {
    const yMm = Math.round(between(random, 200, 1070));
    if (discs.every((disc) => Math.hypot(disc.xMm - xMm, disc.yMm - yMm) >= FREE_MM)) {
      return {
        position: { xMm, yMm },
        angleDeg: Math.round(between(random, -8, 8)),
        powerPct: Math.round(between(random, 55, 85)),
        spinDegPerSec: Math.round(between(random, -180, 180)),
      };
    }
  }
  throw new Error('Nenhum lugar livre para lançar.');
}
