import { Injectable, computed, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { problemOf } from '../core/problem';
import { AuthApi, CurrentUser } from './auth-api';
import { Csrf } from './csrf';

export type SessionStatus = 'loading' | 'anonymous' | 'authenticated' | 'unavailable';

/** Who is playing in this tab. The session itself is a cookie that JavaScript cannot read. */
@Injectable({ providedIn: 'root' })
export class Session {
  private readonly api = inject(AuthApi);
  private readonly csrf = inject(Csrf);
  private readonly currentUser = signal<CurrentUser | null>(null);
  private readonly currentStatus = signal<SessionStatus>('loading');
  private loading: Promise<void> | null = null;
  private readonly leaving = signal(false);

  readonly user = this.currentUser.asReadonly();
  readonly status = this.currentStatus.asReadonly();
  readonly loggingOut = this.leaving.asReadonly();
  readonly playerId = computed(() => this.currentUser()?.playerId ?? null);

  /** Asks the server only while the answer is unknown. */
  async load(): Promise<void> {
    if (this.currentStatus() === 'authenticated' || this.currentStatus() === 'anonymous') {
      return;
    }
    this.loading ??= this.ask().finally(() => (this.loading = null));
    await this.loading;
  }

  rename(displayName: string): void {
    this.currentUser.update((user) => user && { ...user, displayName });
  }

  async logout(): Promise<void> {
    this.leaving.set(true);
    try {
      await firstValueFrom(this.api.logout());
      this.end();
    } finally {
      this.leaving.set(false);
    }
  }

  /**
   * Asks again after the server closed the realtime connection. When the session is over, the 401 takes the
   * player to the login notice, as in any other request; a logout in progress closes the connection too.
   */
  async verify(): Promise<void> {
    if (this.currentStatus() !== 'authenticated' || this.leaving()) {
      return;
    }
    try {
      const user = await firstValueFrom(this.api.me());
      if (this.currentStatus() === 'authenticated') {
        this.currentUser.set(user);
      }
    } catch {
      // The interceptor already handled the 401. Any other failure says nothing about the session.
    }
  }

  end(): void {
    this.csrf.forget();
    this.currentUser.set(null);
    this.currentStatus.set('anonymous');
  }

  private async ask(): Promise<void> {
    try {
      this.currentUser.set(await firstValueFrom(this.api.me()));
      this.currentStatus.set('authenticated');
    } catch (error) {
      this.currentStatus.set(problemOf(error).status === 401 ? 'anonymous' : 'unavailable');
    }
  }
}
