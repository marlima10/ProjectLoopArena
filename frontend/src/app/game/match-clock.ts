import { Component, DestroyRef, computed, effect, inject, input, signal } from '@angular/core';

const TICK_MS = 250;

/**
 * Estimate of the official deadline, using only the difference between two server instants.
 * Reaching zero changes nothing here: the server decides when the time is over.
 */
@Component({
  selector: 'app-match-clock',
  template: `<strong role="timer" [attr.aria-label]="description()" [class.ending]="ending()">{{
    text()
  }}</strong>`,
  styles: `
    strong {
      display: block;
      font-size: 32px;
      font-variant-numeric: tabular-nums;
      line-height: 1.2;
    }

    .ending {
      color: var(--gold);
    }
  `,
})
export class MatchClock {
  readonly deadlineAt = input.required<string | null>();
  readonly serverTime = input.required<string>();

  private readonly secondsLeft = signal<number | null>(null);
  private endsAt: number | null = null;

  protected readonly ending = computed(() => (this.secondsLeft() ?? Infinity) <= 10);
  protected readonly text = computed(() => {
    const seconds = this.secondsLeft();
    if (seconds === null) {
      return '--:--';
    }
    const minutes = Math.floor(seconds / 60);
    return `${String(minutes).padStart(2, '0')}:${String(seconds % 60).padStart(2, '0')}`;
  });
  protected readonly description = computed(() => {
    const seconds = this.secondsLeft();
    return seconds === null ? 'Sem prazo agora' : `Tempo restante: ${String(seconds)} segundos`;
  });

  constructor() {
    effect(() => {
      const deadlineAt = this.deadlineAt();
      const serverTime = this.serverTime();
      this.endsAt =
        deadlineAt === null
          ? null
          : performance.now() + Date.parse(deadlineAt) - Date.parse(serverTime);
      this.tick();
    });
    const ticking = setInterval(() => this.tick(), TICK_MS);
    inject(DestroyRef).onDestroy(() => clearInterval(ticking));
  }

  private tick(): void {
    this.secondsLeft.set(
      this.endsAt === null
        ? null
        : Math.max(0, Math.ceil((this.endsAt - performance.now()) / 1000)),
    );
  }
}
