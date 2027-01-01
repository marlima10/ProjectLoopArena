import { Component, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Session } from '../auth/session';
import { problemOf } from '../core/problem';
import { PlayersApi } from './players-api';

@Component({
  selector: 'app-profile-page',
  template: `
    <form class="panel" aria-labelledby="profile-title" (submit)="save($event, name.value)">
      <h1 id="profile-title">Seu perfil</h1>
      <label for="display-name">Nome público</label>
      <input
        #name
        id="display-name"
        required
        maxlength="32"
        autocomplete="nickname"
        aria-describedby="name-hint"
        [value]="session.user()?.displayName ?? ''"
      />
      <p id="name-hint">
        Os outros jogadores veem este nome. Use até 32 letras, números, espaços, ponto, hífen,
        apóstrofo ou sublinhado.
      </p>
      @if (result(); as result) {
        <p class="notice" [class.failed]="result.failed" role="alert">{{ result.text }}</p>
      }
      <button type="submit" class="primary" [disabled]="busy()">Salvar nome</button>
    </form>
  `,
  styles: `
    form {
      display: grid;
      gap: 12px;
      max-width: 520px;
    }

    h1,
    p {
      margin: 0;
    }

    #name-hint {
      color: var(--muted);
      font-size: 14px;
    }
  `,
})
export class ProfilePage {
  private readonly api = inject(PlayersApi);
  protected readonly session = inject(Session);
  protected readonly busy = signal(false);
  protected readonly result = signal<{ text: string; failed: boolean } | null>(null);

  protected async save(event: Event, name: string): Promise<void> {
    event.preventDefault();
    this.busy.set(true);
    this.result.set(null);
    try {
      const profile = await firstValueFrom(this.api.rename(name));
      this.session.rename(profile.displayName);
      this.result.set({ text: 'Nome salvo.', failed: false });
    } catch (error) {
      this.result.set({ text: problemOf(error).message, failed: true });
    } finally {
      this.busy.set(false);
    }
  }
}
