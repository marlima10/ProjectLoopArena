import { Component, computed, input, output } from '@angular/core';
import { LaunchIntent } from '../state/launch-intent';
import { IntentField } from './intent-field';

const FIELDS: readonly {
  name: keyof LaunchIntent;
  label: string;
  unit: string;
  unitName: string;
  step: number;
}[] = [
  { name: 'lateralMm', label: 'Posição lateral', unit: 'mm', unitName: 'milímetros', step: 5 },
  { name: 'depthMm', label: 'Distância da borda', unit: 'mm', unitName: 'milímetros', step: 5 },
  { name: 'angleDeg', label: 'Ângulo', unit: '°', unitName: 'graus', step: 0.5 },
  { name: 'powerPct', label: 'Força', unit: '%', unitName: 'por cento', step: 0.5 },
  {
    name: 'spinDegPerSec',
    label: 'Giro inicial',
    unit: '°/s',
    unitName: 'graus por segundo',
    step: 5,
  },
];

@Component({
  selector: 'app-launch-controls',
  imports: [IntentField],
  template: `
    @for (field of fields; track field.name) {
      <app-intent-field
        [field]="field.name"
        [label]="field.label"
        [unit]="field.unit"
        [unitName]="field.unitName"
        [step]="field.step"
        [value]="intent()[field.name]"
        [disabled]="!canAim()"
        (valueChange)="change(field.name, $event)"
      />
    }
    <!-- Not "disabled", so the keyboard focus stays here between turns. -->
    <button
      type="button"
      class="primary"
      [attr.aria-disabled]="!canLaunch()"
      (click)="canLaunch() && launched.emit()"
    >
      {{ action() }}
    </button>
  `,
  styles: `
    :host {
      display: grid;
      gap: 15px;
    }

    button {
      padding: 13px;
    }

    @media (min-width: 501px) and (max-width: 950px) {
      :host {
        grid-template-columns: 1fr 1fr;
      }

      button {
        grid-column: 1 / -1;
      }
    }
  `,
})
export class LaunchControls {
  readonly intent = input.required<LaunchIntent>();
  readonly canAim = input.required<boolean>();
  readonly canLaunch = input.required<boolean>();
  readonly shotStatus = input.required<'sending' | 'accepted' | 'unanswered' | null>();
  readonly intentChange = output<Partial<LaunchIntent>>();
  readonly launched = output();

  protected readonly fields = FIELDS;
  protected readonly action = computed(() => {
    switch (this.shotStatus()) {
      case 'sending':
      case 'accepted':
        return 'Enviando…';
      case 'unanswered':
        return 'Enviar novamente';
      default:
        return 'Lançar disco';
    }
  });

  protected change(field: keyof LaunchIntent, value: number): void {
    this.intentChange.emit({ [field]: value });
  }
}
