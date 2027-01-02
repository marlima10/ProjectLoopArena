/** Fewer samples than this above a percentile make it an accident, so it is not reported. */
const SAMPLES_ABOVE = 5;

/** Nearest rank: always a value that was measured. */
export function summarize(values) {
  const sorted = [...values].sort((a, b) => a - b);
  const count = sorted.length;
  const percentile = (percent) =>
    (count * (100 - percent)) / 100 >= SAMPLES_ABOVE ? sorted[Math.ceil((count * percent) / 100) - 1] : null;
  return { count, p50: percentile(50), p95: percentile(95), p99: percentile(99), max: count ? sorted[count - 1] : null };
}

/** jfr prints durations as ISO-8601 with seconds, minutes and hours. */
export function durationMs(text) {
  const match = /^(-)?PT(?:(-?\d+)H)?(?:(-?\d+)M)?(?:(-?[\d.]+)S)?$/.exec(text);
  if (!match) {
    throw new Error(`Duração inválida: ${text}`);
  }
  const [, sign, hours = 0, minutes = 0, seconds = 0] = match;
  return (sign ? -1 : 1) * ((hours * 60 + Number(minutes)) * 60 + Number(seconds)) * 1000;
}
