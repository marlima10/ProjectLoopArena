import { EventPage } from './match-api';
import { DurableEvent, MatchFrame, applyEvent, isDurable, readMatchMessage } from './match-events';
import { MatchSnapshot } from './match-snapshot';

/** What a message changed on the screen. */
export interface SyncChange {
  /** Null when the official state is the same. */
  readonly snapshot: MatchSnapshot | null;
  readonly frames: readonly MatchFrame[];
}

/** What can fill the gap: the stored events after the cursor, or only the complete state. */
export type Gap = 'events' | 'snapshot';

const NOTHING: SyncChange = { snapshot: null, frames: [] };
/** Two seconds of frames, enough for a snapshot to arrive. */
const HELD_FRAMES_LIMIT = 40;
/** Events that may wait, and the longest gap worth reading event by event. A longer one needs the snapshot. */
const HELD_EVENTS_LIMIT = 200;
const TICKS_PER_FRAME = 9;

/**
 * Official state of one match in this tab: a snapshot plus the durable events after it, in the order of `eventSeq`.
 * What arrives too early waits here, and what is old is dropped. While there is a `gap`, only a read can go on.
 */
export class MatchSync {
  private current: MatchSnapshot | null = null;
  private waiting: readonly DurableEvent[] = [];
  private held: readonly MatchFrame[] = [];
  private awaitingSnapshot = true;
  private lastFrameSeq = 0;
  /** Newest event the server is known to have, even if it did not fit here. */
  private newestSeq = 0;

  /** Last durable event included in the state. */
  get cursor(): number {
    return this.current?.lastEventSeq ?? 0;
  }

  /** When the deadline of the official state passes, an event always follows. */
  get deadlineAt(): string | null {
    return this.current?.deadlineAt ?? null;
  }

  /** Null when nothing is known to be missing. */
  get gap(): Gap | null {
    if (this.newestSeq <= this.cursor) {
      return null;
    }
    // The next event is here and still could not be applied.
    const unreadable = this.waiting.at(0)?.eventSeq === this.cursor + 1;
    return !this.current || unreadable || this.newestSeq - this.cursor > HELD_EVENTS_LIMIT
      ? 'snapshot'
      : 'events';
  }

  /** Changes at each frame of a shot that is running. Null when no frame is expected. */
  get expectedFrame(): string | null {
    const shotId = this.current?.shotId;
    return shotId && this.current?.simulation?.status !== 'FAILED_RECOVERY'
      ? `${shotId} ${String(this.lastFrameSeq + 1)}`
      : null;
  }

  /** From a new subscription until its snapshot, everything waits: the state on screen may be too old to go on. */
  awaitSnapshot(): void {
    this.awaitingSnapshot = true;
  }

  /** A snapshot older than the state does not replace it, but what was waiting goes on. */
  acceptSnapshot(snapshot: MatchSnapshot): SyncChange {
    this.awaitingSnapshot = false;
    if (snapshot.lastEventSeq < this.cursor) {
      return this.advance([]);
    }
    this.replace(snapshot);
    const frame = latestFrameOf(snapshot);
    const frames = frame && this.isNext(frame) ? this.take(frame) : [];
    return this.advance(frames);
  }

  acceptEvent(event: DurableEvent): SyncChange {
    return this.acceptEvents([event], event.eventSeq);
  }

  acceptPage({ items, lastEventSeq }: EventPage): SyncChange {
    const events = items.map(readMatchMessage).filter((message) => message !== null);
    return this.acceptEvents(events.filter(isDurable), lastEventSeq);
  }

  acceptFrame(frame: MatchFrame): SyncChange {
    if (this.awaitingSnapshot || !this.current || frame.stateVersion > this.current.stateVersion) {
      this.held = [...this.held, frame].slice(-HELD_FRAMES_LIMIT);
      return NOTHING;
    }
    return this.isNext(frame) ? { snapshot: null, frames: this.take(frame) } : NOTHING;
  }

  private acceptEvents(events: readonly DurableEvent[], newestSeq: number): SyncChange {
    this.newestSeq = Math.max(this.newestSeq, newestSeq);
    const bySeq = new Map([...events, ...this.waiting].map((event) => [event.eventSeq, event]));
    this.waiting = [...bySeq.values()]
      .filter(({ eventSeq }) => eventSeq > this.cursor)
      .sort((a, b) => a.eventSeq - b.eventSeq)
      .slice(0, HELD_EVENTS_LIMIT);
    if (this.awaitingSnapshot) {
      return NOTHING;
    }
    const before = this.current;
    const change = this.advance([]);
    return this.current === before ? NOTHING : change;
  }

  /** Applies the events that directly follow the state, and then the frames that were waiting for them. */
  private advance(frames: readonly MatchFrame[]): SyncChange {
    for (const event of this.waiting) {
      if (!this.current || event.eventSeq > this.cursor + 1) {
        break;
      }
      const next = follows(this.current, event) ? applyEvent(this.current, event) : null;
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

/** Each transition of the match adds one to the version, and all its events share it. */
function follows(match: MatchSnapshot, event: DurableEvent): boolean {
  const step = event.stateVersion - match.stateVersion;
  return event.eventSeq === match.lastEventSeq + 1 && (step === 0 || step === 1);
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
