import { Injectable } from '@angular/core';

/**
 * Estimate of the time of the server. Every instant it sends was already old when it arrived, so the
 * latest estimate is the closest one. It only feeds what is displayed: the server decides every deadline.
 */
@Injectable({ providedIn: 'root' })
export class ServerClock {
  private offsetMs = -Infinity;

  /** Call it as soon as the message arrives. */
  observe(serverTime: string): void {
    const offsetMs = Date.parse(serverTime) - performance.now();
    if (offsetMs > this.offsetMs) {
      this.offsetMs = offsetMs;
    }
  }

  /** Forgets the estimate, because the clock of the server may have been corrected. */
  reset(): void {
    this.offsetMs = -Infinity;
  }

  /** Null while the server has not told its time. */
  msUntil(instant: string): number | null {
    return this.offsetMs === -Infinity
      ? null
      : Date.parse(instant) - performance.now() - this.offsetMs;
  }
}
