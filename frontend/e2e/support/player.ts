import type { APIResponse, Locator, Page } from '@playwright/test';
import { expect } from '@playwright/test';
import type { CsrfToken, CurrentUser } from '../../src/app/auth/auth-api';
import { isOver, type MatchSnapshot, type Team } from '../../src/app/game/state/match-snapshot';
import type { ShotCommand } from '../../src/app/game/state/match-api';
import { Transport } from './transport';

const API = '/api/v1';

export interface ShotAnswer {
  readonly shotId: string;
  readonly commandId: string;
  readonly status: string;
  readonly stateVersion: number;
}

export interface Launch {
  readonly command: ShotCommand;
  readonly status: number;
  readonly answer: ShotAnswer;
}

/** One signed in person, with a browser context that shares nothing with the others. */
export class Player {
  readonly transport: Transport;
  playerId = '';

  constructor(
    readonly page: Page,
    readonly username: string,
  ) {
    this.transport = new Transport(page);
  }

  async signIn(): Promise<void> {
    await this.transport.install();
    await this.page.goto('/');
    await this.page.getByRole('link', { name: 'Entrar para jogar' }).click();
    await this.page.locator('#username').fill(this.username);
    // Not "fill", which would write the password in the log of a failure.
    await this.page
      .locator('#password')
      .evaluate(
        (input: HTMLInputElement, password) => (input.value = password),
        process.env['E2E_PLAYER_PASSWORD'] ?? '',
      );
    await this.page.locator('#kc-login').click();
    await expect(this.page.getByRole('link', { name: 'Jogar' })).toBeVisible();
    this.playerId = (await this.read<CurrentUser>('/auth/me')).playerId;
  }

  get(path: string): Promise<APIResponse> {
    return this.page.request.get(API + path);
  }

  async send(method: 'POST' | 'DELETE', path: string, data?: unknown): Promise<APIResponse> {
    const { headerName, token } = await this.csrf();
    return this.page.request.fetch(API + path, { method, data, headers: { [headerName]: token } });
  }

  csrf(): Promise<CsrfToken> {
    return this.read<CsrfToken>('/auth/csrf');
  }

  officialMatch(matchId: string): Promise<MatchSnapshot> {
    return this.read<MatchSnapshot>(`/matches/${matchId}`);
  }

  async read<T>(path: string): Promise<T> {
    const response = await this.get(path);
    expect(response.status(), `GET ${path.replace(/[0-9a-f-]{36}/g, '{id}')}`).toBe(200);
    return (await response.json()) as T;
  }

  get launchButton(): Locator {
    return this.page.getByRole('button', { name: 'Lançar disco' });
  }

  get resendButton(): Locator {
    return this.page.getByRole('button', { name: 'Enviar novamente' });
  }

  /** The number box of one launch value. */
  exact(label: string): Locator {
    return this.page.getByRole('spinbutton', { name: `${label}, valor exato` });
  }

  async set(label: string, value: number): Promise<void> {
    await this.exact(label).fill(String(value));
    await this.exact(label).press('Enter');
  }

  async waitForTurn(team: Team): Promise<void> {
    const name = team === 'RED' ? 'vermelho' : 'azul';
    await expect(this.page.getByText(`Sua vez, ${name}`)).toBeVisible();
  }

  /** Runs the action that launches and returns what the browser sent and the server answered. */
  async launch(action: () => Promise<void> = () => this.launchButton.click()): Promise<Launch> {
    const [response] = await Promise.all([
      this.page.waitForResponse(
        (candidate) =>
          candidate.request().method() === 'POST' && candidate.url().endsWith('/shots'),
      ),
      action(),
    ]);
    return {
      command: response.request().postDataJSON() as ShotCommand,
      status: response.status(),
      answer: (await response.json()) as ShotAnswer,
    };
  }

  /** What is on screen has to be exactly the official state. */
  async expectOnScreen(match: MatchSnapshot): Promise<void> {
    for (const [team, name] of [
      ['RED', 'Vermelho'],
      ['BLUE', 'Azul'],
    ] as const) {
      const side = this.page.getByRole('region', { name, exact: true });
      const left = match.shotLimitPerTeam - match.shotsUsed[team];
      await expect(side).toContainText(`${String(match.score[team])} pontos na rodada`);
      await expect(side).toContainText(`${String(left)} lançamentos restantes`);
    }
    await expect(this.page.locator('details li')).toHaveText(
      match.discs?.length
        ? match.discs.map(
            ({ team, xMm, yMm }) =>
              `${team === 'RED' ? 'Vermelho' : 'Azul'}: ${xMm.toFixed(0)} mm e ${yMm.toFixed(0)} mm`,
          )
        : ['Nenhum disco na mesa.'],
    );
  }

  /** Ends the match in progress and leaves the room, so the next test starts from nothing. */
  async leaveEverything(roomId: string | null): Promise<void> {
    await this.transport.restore();
    const { items } = await this.read<{ items: MatchSnapshot[] }>('/players/me/matches?size=1');
    const match = items.find(({ phase }) => !isOver(phase));
    if (match) {
      await this.send('POST', `/matches/${match.matchId}/resign`);
      await expect
        .poll(async () => isOver((await this.officialMatch(match.matchId)).phase), {
          timeout: 35_000,
        })
        .toBe(true);
    }
    if (roomId) {
      await this.send('DELETE', `/rooms/${roomId}/members/me`);
    }
  }
}
