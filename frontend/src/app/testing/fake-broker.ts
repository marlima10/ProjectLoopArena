/** One STOMP frame, as the client wrote it. */
interface SentFrame {
  readonly command: string;
  readonly headers: Readonly<Record<string, string>>;
}

/**
 * Server side of `/ws` for the tests: it speaks STOMP over a replaced WebSocket, so the real client library runs.
 * It follows docs/WEBSOCKET.md: no receipt for a subscription, and an ERROR always closes the connection.
 */
export class FakeBroker {
  readonly sockets: FakeSocket[] = [];
  /** Codes that refuse the next connections, in order. */
  readonly refusals: string[] = [];

  install(): void {
    const connect = (url: string) => this.accept(url);
    vi.stubGlobal(
      'WebSocket',
      // Called with "new", which an arrow function does not accept.
      function (url: string) {
        return connect(url);
      },
    );
  }

  get socket(): FakeSocket {
    const socket = this.sockets.at(-1);
    if (!socket) {
      throw new Error('No WebSocket was opened');
    }
    return socket;
  }

  get destinations(): string[] {
    return this.sockets.flatMap((socket) => [...socket.subscriptions.values()]);
  }

  publish(destination: string, body: unknown): void {
    this.sockets.forEach((socket) => socket.publish(destination, body));
  }

  private accept(url: string): FakeSocket {
    const socket = new FakeSocket(url, () => this.refusals.shift());
    this.sockets.push(socket);
    return socket;
  }
}

export class FakeSocket {
  readonly sent: SentFrame[] = [];
  /** Destination of each subscription, by its id. */
  readonly subscriptions = new Map<string, string>();
  readyState = 0;
  onopen: (() => void) | null = null;
  onmessage: ((event: { data: string }) => void) | null = null;
  onclose: ((event: { code: number; reason: string }) => void) | null = null;

  constructor(
    readonly url: string,
    private readonly refusal: () => string | undefined,
  ) {
    queueMicrotask(() => {
      this.readyState = 1;
      this.onopen?.();
    });
  }

  send(data: string): void {
    if (data === '\n') {
      return;
    }
    const [command, ...lines] = data.slice(0, data.indexOf('\n\n')).split('\n');
    const headers = Object.fromEntries(
      lines.map((line) => [line.slice(0, line.indexOf(':')), line.slice(line.indexOf(':') + 1)]),
    );
    this.sent.push({ command, headers });
    queueMicrotask(() => this.answer(command, headers));
  }

  /** The code is the one the server closes with, as 1008 for a session that ended. */
  close(code = 1000): void {
    if (this.readyState !== 3) {
      this.readyState = 3;
      this.subscriptions.clear();
      this.onclose?.({ code, reason: '' });
    }
  }

  refuse(code: string): void {
    this.write('ERROR', { message: code }, JSON.stringify({ code }));
    this.close(1002);
  }

  publish(destination: string, body: unknown): void {
    const text = typeof body === 'string' ? body : JSON.stringify(body);
    this.subscriptions.forEach((current, subscription) => {
      if (current === destination) {
        this.write('MESSAGE', { destination, subscription, 'message-id': 'm-1' }, text);
      }
    });
  }

  private answer(command: string, headers: Readonly<Record<string, string>>): void {
    switch (command) {
      case 'CONNECT': {
        const refusal = this.refusal();
        if (refusal) {
          this.refuse(refusal);
        } else {
          this.write('CONNECTED', { version: '1.2', 'heart-beat': '10000,10000' });
        }
        break;
      }
      case 'SUBSCRIBE':
        this.subscriptions.set(headers['id'], headers['destination']);
        break;
      case 'UNSUBSCRIBE':
        this.subscriptions.delete(headers['id']);
        break;
      case 'DISCONNECT':
        this.write('RECEIPT', { 'receipt-id': headers['receipt'] });
        this.close();
        break;
      default:
        this.refuse('FORBIDDEN');
    }
  }

  private write(command: string, headers: Record<string, string>, body = ''): void {
    const lines = Object.entries(headers).map(([name, value]) => `${name}:${value}\n`);
    this.onmessage?.({ data: `${command}\n${lines.join('')}\n${body}\0` });
  }
}
