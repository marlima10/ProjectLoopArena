import { DurableEvent, MatchFrame, applyEvent } from './match-events';
import { MatchSnapshot } from './match-snapshot';

/** What a message changed on the screen. */
export interface SyncChange {
  /** Null when the official state is the same. */
  readonly snapshot: MatchSnapshot | null;
  readonly frames: readonly MatchFrame[];
}

const NOTHING: SyncChange = { snapshot: null, frames: [] };
/** Two seconds of frames, enough for a snapshot to arrive. */
const HELD_FRAMES_LIMIT = 40;
const TICKS_PER_FRAME = 9;

/**
 * Official state of one match in this tab: a snapshot plus the durable events after it, in the order of `eventSeq`.
 * What arrives too early waits here, and what is old is dropped. While `incomplete`, an event is missing and only a
 * read can fill the gap: today the whole snapshot, and in task 5.5 also GET events from `cursor`.
 */
export class MatchSync {
  private current: MatchSnapshot | null = null;
  private waiting: readonly DurableEvent[] = [];
  private held: readonly MatchFrame[] = [];
  private lastFrameSeq = 0;

  /** Last durable event included in the state. */
  get cursor(): number {
    return this.current?.lastEventSeq ?? 0;
  }

  get incomplete(): boolean {
    return this.waiting.length > 0;
  }

  /** Changes at each frame of a shot that is running. Null when no frame is expected. */
  get expectedFrame(): string | null {
    const shotId = this.current?.shotId;
    return shotId && this.current?.simulation?.status !== 'FAILED_RECOVERY'
      ? `${shotId} ${String(this.lastFrameSeq + 1)}`
      : null;
  }

  /** A snapshot that was read before the last event changes nothing. */
  acceptSnapshot(snapshot: MatchSnapshot): SyncChange {
    if (snapshot.lastEventSeq < this.cursor) {
      return this.changed([]);
    }
    this.replace(snapshot);
    const frame = latestFrameOf(snapshot);
    const frames = frame && this.isNext(frame) ? this.take(frame) : [];
    return this.advance(frames);
  }

  acceptEvent(event: DurableEvent): SyncChange {
    this.waiting = [...this.waiting, event].sort((a, b) => a.eventSeq - b.eventSeq);
    const before = this.current;
    const change = this.advance([]);
    return this.current === before ? NOTHING : change;
  }

  acceptFrame(frame: MatchFrame): SyncChange {
    if (!this.current || frame.stateVersion > this.current.stateVersion) {
      this.held = [...this.held, frame].slice(-HELD_FRAMES_LIMIT);
      return NOTHING;
    }
    return this.isNext(frame) ? { snapshot: null, frames: this.take(frame) } : NOTHING;
  }

  /** Applies the events that directly follow the state, and then the frames that were waiting for them. */
  private advance(frames: readonly MatchFrame[]): SyncChange {
    for (const event of this.waiting) {
      if (!this.current || event.eventSeq > this.cursor + 1) {
        break;
      }
      const next = event.eventSeq === this.cursor + 1 ? applyEvent(this.current, event) : null;
      if (next) {
        this.replace(next);
      } else if (event.eventSeq > this.cursor) {
        break;
      }
    }
    this.waiting = this.current
      ? this.waiting.filter((event) => event.eventSeq > this.cursor)
      : this.waiting;
    const held = this.held;
    this.held = [];
    const released = held.flatMap((frame) => this.acceptFrame(frame).frames);
    return this.changed([...frames, ...released]);
  }

  private changed(frames: readonly MatchFrame[]): SyncChange {
    return { snapshot: this.current, frames };
  }

  private replace(snapshot: MatchSnapshot): void {
    if (snapshot.shotId !== this.current?.shotId) {
      this.lastFrameSeq = 0;
    }
    this.current = snapshot;
  }

  private isNext(frame: MatchFrame): boolean {
    return (
      frame.shotId === this.current?.shotId &&
      frame.stateVersion === this.current.stateVersion &&
      frame.frameSeq > this.lastFrameSeq
    );
  }

  private take(frame: MatchFrame): readonly MatchFrame[] {
    this.lastFrameSeq = frame.frameSeq;
    return [frame];
  }
}

/** During a shot, the snapshot brings the same latest frame the WebSocket sent. */
function latestFrameOf({
  shotId,
  stateVersion,
  frameSeq,
  discs,
}: MatchSnapshot): MatchFrame | null {
  return shotId && frameSeq && discs
    ? { shotId, stateVersion, frameSeq, tick: frameSeq * TICKS_PER_FRAME, discs }
    : null;
}
