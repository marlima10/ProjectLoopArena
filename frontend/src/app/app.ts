import { Component, inject, signal } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { Session } from './auth/session';
import { problemOf } from './core/problem';

@Component({
  selector: 'app-root',
  imports: [RouterLink, RouterLinkActive, RouterOutlet],
  templateUrl: './app.html',
  styleUrl: './app.css',
})
export class App {
  private readonly router = inject(Router);
  protected readonly session = inject(Session);
  protected readonly leaving = signal(false);
  protected readonly logoutProblem = signal<string | null>(null);

  constructor() {
    void this.session.load();
  }

  protected async logout(): Promise<void> {
    this.leaving.set(true);
    this.logoutProblem.set(null);
    try {
      await this.session.logout();
    } catch (error) {
      if (problemOf(error).status !== 401) {
        this.logoutProblem.set('Não foi possível sair. Tente novamente.');
        return;
      }
    } finally {
      this.leaving.set(false);
    }
    await this.router.navigateByUrl('/');
  }

  /** A plain "#content" link would resolve against <base href="/"> and leave the current route. */
  protected skipToContent(event: Event, content: HTMLElement): void {
    event.preventDefault();
    content.focus();
  }
}
