import type { Page, WebSocketRoute } from '@playwright/test';
import type { DurableEvent } from '../../src/app/game/state/match-events';

interface Delivered {
  readonly type: string;
  readonly [field: string]: unknown;
}

/**
 * The network of one player. Every message goes through the real server connection, opened by the browser with its
 * own cookie and origin; this only records, delays or cuts it.
 */
export class Transport {
  /** JSON messages that reached the browser, in order. */
  readonly delivered: Delivered[] = [];
  private connection: { browser: WebSocketRoute; server: WebSocketRoute } | null = null;
  private held: (() => void)[] | null = null;

  constructor(private readonly page: Page) {}

  /** Has to run before the application opens. */
  async install(): Promise<void> {
    await this.page.routeWebSocket(/\/ws$/, (browser) => {
      const server = browser.connectToServer();
      this.connection = { browser, server };
      server.onMessage((message) => {
        const deliver = () => {
          this.record(message.toString());
          browser.send(message);
        };
        if (this.held) {
          this.held.push(deliver);
        } else {
          deliver();
        }
      });
    });
  }

  /** The browser loses the network: requests fail and the open connection ends on both sides. */
  async interrupt(): Promise<void> {
    await this.page.context().setOffline(true);
    await this.connection?.server.close();
    await this.connection?.browser.close();
    this.connection = null;
  }

  async restore(): Promise<void> {
    await this.page.context().setOffline(false);
  }

  /** What the server sends waits, as in a slow network. */
  hold(): void {
    this.held ??= [];
  }

  release(): void {
    const waiting = this.held ?? [];
    this.held = null;
    waiting.forEach((deliver) => deliver());
  }

  events(type: DurableEvent['type']): DurableEvent[] {
    return this.delivered.filter((message) => message.type === type) as unknown as DurableEvent[];
  }

  framesOf(shotId: string): number {
    return this.delivered.filter(
      (message) => message.type === 'GAME_STATE_UPDATED' && message['shotId'] === shotId,
    ).length;
  }

  private record(frame: string): void {
    if (frame.startsWith('MESSAGE\n')) {
      const body = frame.slice(frame.indexOf('\n\n') + 2, frame.lastIndexOf('\0'));
      this.delivered.push(JSON.parse(body) as Delivered);
    }
  }
}
