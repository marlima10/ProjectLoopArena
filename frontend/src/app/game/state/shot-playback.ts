import { MatchFrame } from './match-events';
import { Disc } from './match-snapshot';

const TICKS_PER_MS = 0.18;
/** Two frames behind the server, so the next one is usually here before it is needed. */
const DELAY_TICKS = 18;

/** Three seconds. In a hidden tab nothing is painted, and only painting drops the frames already shown. */
const KEPT_FRAMES = 60;

/**
 * Movement of one shot between the frames of the server. It only blends two received positions: without a newer
 * frame the discs stop, because guessing the rest would be physics.
 */
export class ShotPlayback {
  private frames: readonly MatchFrame[] = [];
  /** Tick of the server when the local clock was at zero, by the frame that arrived with the least delay. */
  private startTick = -Infinity;

  constructor(readonly shotId: string) {}

  /** Frames of this shot only, in the order of `frameSeq`. */
  add(frame: MatchFrame, nowMs: number): void {
    this.startTick = Math.max(this.startTick, frame.tick - nowMs * TICKS_PER_MS);
    this.frames = [...this.frames, frame].slice(-KEPT_FRAMES);
  }

  /** Null before the first frame. */
  discsAt(nowMs: number): readonly Disc[] | null {
    if (this.frames.length === 0) {
      return null;
    }
    const tick = this.startTick + nowMs * TICKS_PER_MS - DELAY_TICKS;
    const ahead = this.frames.findIndex((frame) => frame.tick > tick);
    this.frames = this.frames.slice(ahead < 0 ? -1 : Math.max(0, ahead - 1));
    const from = this.frames[0];
    const to = this.frames.at(1);
    return to && tick > from.tick
      ? blend(from.discs, to.discs, (tick - from.tick) / (to.tick - from.tick))
      : from.discs;
  }
}

function blend(from: readonly Disc[], to: readonly Disc[], progress: number): readonly Disc[] {
  const targets = new Map(to.map((disc) => [disc.id, disc]));
  return from.map((disc) => {
    const target = targets.get(disc.id);
    return target
      ? {
          ...disc,
          xMm: disc.xMm + (target.xMm - disc.xMm) * progress,
          yMm: disc.yMm + (target.yMm - disc.yMm) * progress,
          angleDeg: disc.angleDeg + shortestTurn(disc.angleDeg, target.angleDeg) * progress,
        }
      : disc;
  });
}

/** The same direction may come as 179° in one frame and -179° in the next. */
function shortestTurn(from: number, to: number): number {
  return ((((to - from) % 360) + 540) % 360) - 180;
}
