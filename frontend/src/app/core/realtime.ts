import { DestroyRef, Injectable, effect, inject, signal, untracked } from '@angular/core';
import { Client, IMessage, StompHeaders, StompSubscription } from '@stomp/stompjs';
import { Observable, Subscriber, Subscription, take } from 'rxjs';
import { CsrfToken } from '../auth/auth-api';
import { Csrf } from '../auth/csrf';
import { Session } from '../auth/session';

export type RealtimeStatus = 'idle' | 'connecting' | 'connected' | 'lost';

export type RealtimeSignal =
  /** The subscriptions were sent. What happened before them has to be read by REST. Repeats at each connection. */
  | { readonly type: 'subscribed' }
  /** Nothing else arrives until the next `subscribed`. The code is the one of the refusal, if there was one. */
  | { readonly type: 'closed'; readonly code: string | null }
  /** The body is null when it is not valid JSON. */
  | { readonly type: 'message'; readonly destination: string; readonly body: unknown };

interface Watcher {
  readonly destinations: readonly string[];
  readonly signals: Subscriber<RealtimeSignal>;
  subscriptions: readonly StompSubscription[];
}

/** Server limits of docs/WEBSOCKET.md: it closes a connection that stays silent for 30 s. */
const HEARTBEAT_MS = 10_000;
const CONNECTION_LIMIT_MS = 10_000;
/**
 * The server does not confirm a subscription, so `subscribed` only tells that it was sent. Something may be stored
 * after the read that follows it and published before the server handles the subscription. A second read after this
 * time shows it, even when no other message comes to reveal the gap. Task 5.5 has to close what is left: a server
 * slower than this.
 */
export const CONFIRMATION_MS = 1_500;
/** Keeps the connection while the player goes from the room to the match. */
const IDLE_LIMIT_MS = 5_000;

/**
 * The only WebSocket of this tab, open while some screen watches it. It never publishes: commands go through REST.
 * Task 5.5 adds the automatic retry by calling `reconnect` when the status becomes "lost"; the watchers stay
 * registered and receive `subscribed` again.
 */
@Injectable({ providedIn: 'root' })
export class Realtime {
  private readonly csrf = inject(Csrf);
  private readonly session = inject(Session);
  private readonly watchers = new Set<Watcher>();
  private readonly currentStatus = signal<RealtimeStatus>('idle');
  private tokenRead: Subscription | null = null;
  private client: Client | null = null;
  private idleTimer: ReturnType<typeof setTimeout> | undefined;

  readonly status = this.currentStatus.asReadonly();

  constructor() {
    effect(() => {
      if (this.session.status() === 'anonymous') {
        untracked(() => this.close());
      }
    });
    inject(DestroyRef).onDestroy(() => this.close());
  }

  /** Destinations the server already showed this player by REST: a refused one closes the whole connection. */
  watch(destinations: readonly string[]): Observable<RealtimeSignal> {
    return new Observable((signals) => {
      const watcher: Watcher = { destinations, signals, subscriptions: [] };
      this.watchers.add(watcher);
      clearTimeout(this.idleTimer);
      if (this.currentStatus() === 'connected') {
        this.subscribe(watcher);
      } else {
        this.reconnect();
      }
      return () => this.release(watcher);
    });
  }

  /** Makes one attempt, unless there is a connection or an attempt already. */
  reconnect(): void {
    if (this.currentStatus() === 'idle' || this.currentStatus() === 'lost') {
      this.connect();
    }
  }

  private connect(csrfRenewed = false): void {
    this.currentStatus.set('connecting');
    this.tokenRead = this.csrf
      .token()
      .pipe(take(1))
      .subscribe({
        next: (token) => this.open(token, csrfRenewed),
        error: () => this.lose(null),
      });
  }

  private open(token: CsrfToken, csrfRenewed: boolean): void {
    let refusal: string | null = null;
    const client = new Client();
    client.brokerURL = new URL('/ws', location.href.replace(/^http/, 'ws')).href;
    client.connectHeaders = new StompHeaders();
    client.connectHeaders[token.headerName] = token.token;
    client.heartbeatIncoming = HEARTBEAT_MS;
    client.heartbeatOutgoing = HEARTBEAT_MS;
    client.connectionTimeout = CONNECTION_LIMIT_MS;
    client.reconnectDelay = 0;
    // Otherwise a dead network would delay the news of the lost connection until the socket gives up.
    client.discardWebsocketOnCommFailure = true;
    client.onConnect = () => {
      if (this.client === client) {
        this.currentStatus.set('connected');
        this.watchers.forEach((watcher) => this.subscribe(watcher));
      }
    };
    client.onStompError = ({ headers }) => (refusal = headers['message'] ?? null);
    client.onWebSocketClose = () => {
      if (this.client !== client) {
        return;
      }
      this.discardClient();
      // As in the HTTP interceptor, a refused token is renewed once.
      if (refusal === 'CSRF_INVALID' && !csrfRenewed) {
        this.csrf.forget();
        this.connect(true);
      } else {
        this.lose(refusal);
      }
    };
    this.client = client;
    client.activate();
  }

  private subscribe(watcher: Watcher): void {
    const client = this.client;
    if (!client) {
      return;
    }
    watcher.subscriptions = watcher.destinations.map((destination) =>
      client.subscribe(destination, (message) =>
        watcher.signals.next({ type: 'message', destination, body: bodyOf(message) }),
      ),
    );
    watcher.signals.next({ type: 'subscribed' });
  }

  private release(watcher: Watcher): void {
    this.watchers.delete(watcher);
    if (this.client?.connected) {
      watcher.subscriptions.forEach((subscription) => subscription.unsubscribe());
    }
    if (this.watchers.size === 0) {
      clearTimeout(this.idleTimer);
      this.idleTimer = setTimeout(() => this.close(), IDLE_LIMIT_MS);
    }
  }

  private lose(code: string | null): void {
    this.currentStatus.set('lost');
    // The session may have ended, or changed with a login in another tab; then its token is no longer valid.
    this.csrf.forget();
    void this.session.verify();
    [...this.watchers].forEach((watcher) => {
      watcher.subscriptions = [];
      watcher.signals.next({ type: 'closed', code });
    });
  }

  private close(): void {
    clearTimeout(this.idleTimer);
    this.tokenRead?.unsubscribe();
    this.discardClient();
    this.currentStatus.set('idle');
  }

  private discardClient(): void {
    const client = this.client;
    this.client = null;
    void client?.deactivate();
  }
}

function bodyOf(message: IMessage): unknown {
  try {
    return JSON.parse(message.body);
  } catch {
    return null;
  }
}
