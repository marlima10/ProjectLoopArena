import { Component, computed, inject, input } from '@angular/core';
import { Realtime } from './realtime';

/** Tells whether what is on screen is being updated, and lets the player ask for a new connection. */
@Component({
  selector: 'app-realtime-status',
  template: `
    @if (interrupted()) {
      <div class="notice failed">
        <p role="alert">
          A conexão em tempo real caiu. Estamos tentando reconectar, e o que está na tela pode estar
          desatualizado.
        </p>
        <button type="button" (click)="realtime.reconnect()">Reconectar agora</button>
      </div>
    } @else {
      <p class="status" role="status">{{ text() }}</p>
    }
  `,
  styles: `
    p {
      margin: 0;
    }

    .status {
      min-height: 1.5em;
      color: var(--muted);
      font-size: 14px;
    }

    .notice {
      display: flex;
      flex-wrap: wrap;
      gap: 10px;
      align-items: center;
    }
  `,
})
export class RealtimeStatusLine {
  /** The connection is open, but the official state is still being read. */
  readonly syncing = input(false);

  protected readonly realtime = inject(Realtime);
  /** One notice for all the attempts, so it is not announced again at each of them. */
  protected readonly interrupted = computed(() => {
    const status = this.realtime.status();
    return status === 'lost' || status === 'reconnecting';
  });
  protected readonly text = computed(() => {
    switch (this.realtime.status()) {
      case 'connecting':
        return 'Conectando ao tempo real…';
      case 'connected':
        return this.syncing() ? 'Atualizando o estado oficial…' : 'Conectado em tempo real';
      default:
        return '';
    }
  });
}
