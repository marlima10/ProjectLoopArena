import { Component, computed, input, output } from '@angular/core';
import { INTENT_LIMITS, LaunchIntent, limitIntent } from '../state/launch-intent';

/** One launch value: a slider for speed and a number box for precision, both usable by keyboard. */
@Component({
  selector: 'app-intent-field',
  template: `
    <label [attr.for]="field()">{{ label() }}</label>
    <span class="exact">
      <input
        type="number"
        [attr.aria-label]="label() + ', valor exato em ' + unitName()"
        [min]="limits().min"
        [max]="limits().max"
        step="any"
        [value]="value()"
        [disabled]="disabled()"
        (change)="enter($event)"
      />
      <span aria-hidden="true">{{ unit() }}</span>
    </span>
    <input
      type="range"
      [id]="field()"
      [min]="limits().min"
      [max]="limits().max"
      [step]="step()"
      [value]="value()"
      [attr.aria-valuetext]="value() + ' ' + unitName()"
      [disabled]="disabled()"
      (input)="enter($event)"
    />
  `,
  styles: `
    :host {
      display: grid;
      grid-template-columns: 1fr auto;
      gap: 6px 8px;
      align-items: center;
    }

    label {
      font-size: 14px;
      font-weight: 650;
    }

    .exact {
      display: flex;
      gap: 5px;
      align-items: center;
      color: var(--gold);
      font-size: 14px;
    }

    input[type='number'] {
      width: 84px;
      padding: 4px 6px;
      color: var(--gold);
      text-align: right;
    }

    input[type='range'] {
      grid-column: 1 / -1;
      width: 100%;
      min-height: 24px;
      margin: 0;
      accent-color: var(--gold);
    }
  `,
})
export class IntentField {
  readonly field = input.required<keyof LaunchIntent>();
  readonly label = input.required<string>();
  readonly unit = input.required<string>();
  readonly unitName = input.required<string>();
  readonly step = input.required<number>();
  readonly value = input.required<number>();
  readonly disabled = input(false);
  readonly valueChange = output<number>();

  protected readonly limits = computed(() => INTENT_LIMITS[this.field()]);

  protected enter(event: Event): void {
    const box = event.target as HTMLInputElement;
    const typed = box.valueAsNumber;
    const value = Number.isFinite(typed) ? limitIntent(this.field(), typed) : this.value();
    if (box.type === 'number') {
      // The bound value may not change, so Angular would leave the refused text on screen.
      box.value = String(value);
    }
    this.valueChange.emit(value);
  }
}
