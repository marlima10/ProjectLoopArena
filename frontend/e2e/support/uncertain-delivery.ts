import type { Route } from '@playwright/test';
import type { ShotCommand } from '../../src/app/game/state/match-api';
import type { Launch, Player, ShotAnswer } from './player';

/**
 * The server receives and accepts the first shot, but the browser gets neither the answer nor any news of the match
 * until `restore`. The next shots are answered normally.
 */
export class UncertainDelivery {
  /** Real answers of the server, including the one the browser never saw. */
  readonly answers: Launch[] = [];
  private newsBlocked = false;

  private constructor(
    private readonly player: Player,
    private readonly address: string,
  ) {}

  static async prepare(player: Player, matchId: string): Promise<UncertainDelivery> {
    const delivery = new UncertainDelivery(player, `**/api/v1/matches/${matchId}`);
    await player.page.route(`${delivery.address}/shots`, (route) => delivery.forward(route));
    for (const news of [delivery.address, `${delivery.address}/events?*`]) {
      await player.page.route(news, (route) => delivery.readNews(route));
    }
    return delivery;
  }

  async restore(): Promise<void> {
    this.newsBlocked = false;
    this.player.transport.release();
    await this.player.page.unrouteAll({ behavior: 'wait' });
  }

  private async forward(route: Route): Promise<void> {
    const lost = this.answers.length === 0;
    if (lost) {
      // Before the request, so the event of the accepted shot cannot win the race.
      this.newsBlocked = true;
      this.player.transport.hold();
    }
    const response = await route.fetch();
    this.answers.push({
      command: route.request().postDataJSON() as ShotCommand,
      status: response.status(),
      answer: (await response.json()) as ShotAnswer,
    });
    await (lost ? route.abort('connectionreset') : route.fulfill({ response }));
  }

  private readNews(route: Route): Promise<void> {
    return this.newsBlocked ? route.abort('connectionreset') : route.continue();
  }
}
