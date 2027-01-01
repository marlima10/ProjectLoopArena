import { Component, DestroyRef, computed, effect, inject, input, signal } from '@angular/core';
import { ServerClock } from '../core/server-clock';

const TICK_MS = 250;

/**
 * Time left until an official deadline, by the estimated clock of the server.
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

  private readonly clock = inject(ServerClock);
  private readonly secondsLeft = signal<number | null>(null);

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
      this.tick(this.deadlineAt());
    });
    const ticking = setInterval(() => this.tick(this.deadlineAt()), TICK_MS);
    inject(DestroyRef).onDestroy(() => clearInterval(ticking));
  }

  private tick(deadlineAt: string | null): void {
    const msLeft = deadlineAt === null ? null : this.clock.msUntil(deadlineAt);
    this.secondsLeft.set(msLeft === null ? null : Math.max(0, Math.ceil(msLeft / 1000)));
  }
}
