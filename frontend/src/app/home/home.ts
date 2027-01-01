import { Component, computed, effect, inject, input } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { LOGIN_URL } from '../auth/auth-api';
import { ReturnPath } from '../auth/return-path';
import { Session } from '../auth/session';

const LOGIN_NOTICES: Partial<Record<string, string>> = {
  failed: 'Não foi possível entrar. Tente novamente.',
  required: 'Entre para continuar.',
  expired: 'Sua sessão terminou. Entre novamente para continuar.',
};

@Component({
  selector: 'app-home',
  imports: [RouterLink],
  templateUrl: './home.html',
  styleUrl: './home.css',
})
export class Home {
  /** Query parameter: "failed" comes from the server, the others from this application. */
  readonly login = input<string>();

  protected readonly session = inject(Session);
  protected readonly loginUrl = LOGIN_URL;
  protected readonly notice = computed(() => LOGIN_NOTICES[this.login() ?? ''] ?? null);

  constructor() {
    const router = inject(Router);
    const returnPath = inject(ReturnPath);
    // The login always comes back to this page.
    effect(() => {
      if (this.session.status() === 'authenticated') {
        const path = returnPath.take();
        if (path) {
          void router.navigateByUrl(path, { replaceUrl: true });
        }
      }
    });
  }
}
