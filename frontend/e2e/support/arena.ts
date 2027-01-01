import {
  test as base,
  expect,
  type Browser,
  type BrowserContextOptions,
  type Page,
} from '@playwright/test';
import type { MatchSnapshot, Team } from '../../src/app/game/state/match-snapshot';
import { runCleanup } from './cleanup';
import { usernameOf, type Role } from './identities';
import { Player } from './player';

export { expect };

/** A match in progress between two browsers. */
export interface Duel {
  readonly matchId: string;
  readonly owner: Player;
  readonly guest: Player;
  /** Who launches first is drawn by the server. */
  readonly starter: Player;
  readonly second: Player;
  readonly teamOf: (player: Player) => Team;
}

export class Arena {
  private readonly pages: Page[] = [];
  private readonly players: Player[] = [];
  private roomId: string | null = null;

  constructor(
    private readonly browser: Browser,
    private readonly worker: number,
  ) {}

  async signIn(role: Role, options: BrowserContextOptions = {}): Promise<Player> {
    const player = new Player(await this.openPage(options), usernameOf(role, this.worker));
    await player.signIn();
    this.players.push(player);
    return player;
  }

  async openPage(options: BrowserContextOptions = {}): Promise<Page> {
    const context = await this.browser.newContext({
      baseURL: process.env['E2E_BASE_URL'],
      ...options,
    });
    const page = await context.newPage();
    this.pages.push(page);
    return page;
  }

  /** Creates a private room by the interface and returns its invite. */
  async createPrivateRoom(owner: Player): Promise<{ roomId: string; invite: string }> {
    const { page } = owner;
    await page.getByRole('link', { name: 'Jogar' }).click();
    await page.getByLabel('Nome da sala').fill(`Sala E2E ${String(this.worker)}`);
    await page.getByLabel('Sala privada, só para quem tiver o convite').check();
    await page.getByRole('button', { name: 'Criar sala' }).click();
    const invite = await page.getByLabel('Envie este link para o outro jogador').inputValue();
    const roomId = new URL(page.url()).pathname.split('/')[2];
    this.roomId = roomId;
    return { roomId, invite };
  }

  async acceptInvite(guest: Player, invite: string): Promise<void> {
    await guest.page.goto(invite);
    await guest.page.getByRole('button', { name: 'Entrar na sala' }).click();
    await expect(guest.page.getByRole('button', { name: 'Estou pronto' })).toBeVisible();
  }

  /** Both say they are ready and the owner starts. Each browser goes to the match by itself. */
  async startMatch(owner: Player, guest: Player): Promise<Duel> {
    await owner.page.getByRole('button', { name: 'Estou pronto' }).click();
    await guest.page.getByRole('button', { name: 'Estou pronto' }).click();
    await owner.page.getByRole('button', { name: 'Iniciar partida' }).click();
    await Promise.all([owner, guest].map(({ page }) => page.waitForURL('**/partidas/*')));
    const matchId = new URL(owner.page.url()).pathname.split('/')[2];
    const match = await owner.officialMatch(matchId);
    const teamOf = (player: Player) => teamIn(match, player);
    const starter = match.turnTeam === teamOf(owner) ? owner : guest;
    const second = starter === owner ? guest : owner;
    await starter.waitForTurn(teamOf(starter));
    for (const { page } of [owner, guest]) {
      await expect(page.getByText('Conectado em tempo real')).toBeVisible();
    }
    return { matchId, owner, guest, starter, second, teamOf };
  }

  async openDuel(guestOptions: BrowserContextOptions = {}): Promise<Duel> {
    const [owner, guest] = await Promise.all([
      this.signIn('dono'),
      this.signIn('convidado', guestOptions),
    ]);
    const { invite } = await this.createPrivateRoom(owner);
    await this.acceptInvite(guest, invite);
    return this.startMatch(owner, guest);
  }

  /** Cleans up after every player, even when one of them fails, so the next test is not affected. */
  async close(): Promise<void> {
    await runCleanup([
      ...this.players.map((player) => ({
        name: `partida e sala de ${player.username}`,
        run: () => player.leaveEverything(this.roomId),
      })),
      ...this.pages.map((page) => ({ name: 'navegador', run: () => page.context().close() })),
    ]);
  }
}

function teamIn(match: MatchSnapshot, player: Player): Team {
  const team = match.players.find(({ playerId }) => playerId === player.playerId)?.team;
  if (!team) {
    throw new Error(`${player.username} não está na partida.`);
  }
  return team;
}

/** Waits for the turn after a shot and checks that the two browsers show the same official state. */
export async function expectSameOfficialState(duel: Duel, turnOf: Player): Promise<MatchSnapshot> {
  await turnOf.waitForTurn(duel.teamOf(turnOf));
  const [seenByOwner, seenByGuest] = await Promise.all(
    [duel.owner, duel.guest].map((player) => player.officialMatch(duel.matchId)),
  );
  expect({ ...seenByGuest, serverTime: '' }).toEqual({ ...seenByOwner, serverTime: '' });
  await duel.owner.expectOnScreen(seenByOwner);
  await duel.guest.expectOnScreen(seenByOwner);
  return seenByOwner;
}

export const test = base.extend<{ arena: Arena }>({
  arena: async ({ browser }, use, testInfo) => {
    const arena = new Arena(browser, testInfo.parallelIndex);
    await use(arena);
    await arena.close();
  },
});
