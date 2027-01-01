import { provideHttpClient, withInterceptors, withNoXsrfProtection } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Subscription } from 'rxjs';
import { csrfInterceptor, sessionInterceptor } from '../auth/auth-interceptors';
import { Session } from '../auth/session';
import { FakeBroker } from '../testing/fake-broker';
import { ME } from '../testing/fixtures';
import { Realtime, RealtimeSignal } from './realtime';

const TOPIC = '/topic/matches/m/events';
const CSRF_URL = '/api/v1/auth/csrf';
const ME_URL = '/api/v1/auth/me';
const LOGOUT_URL = '/api/v1/auth/logout';

describe('Realtime', () => {
  let broker: FakeBroker;
  let http: HttpTestingController;
  let realtime: Realtime;
  let session: Session;
  let tokens: number;

  beforeEach(async () => {
    vi.useFakeTimers();
    // The longest wait of each step, so the times below are exact.
    vi.spyOn(Math, 'random').mockReturnValue(1);
    broker = new FakeBroker();
    broker.install();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        provideHttpClient(
          withNoXsrfProtection(),
          withInterceptors([sessionInterceptor, csrfInterceptor]),
        ),
        provideHttpClientTesting(),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    session = TestBed.inject(Session);
    realtime = TestBed.inject(Realtime);
    tokens = 0;
    const loading = session.load();
    http.expectOne(ME_URL).flush(ME);
    await loading;
  });

  afterEach(() => {
    TestBed.resetTestingModule();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
    vi.useRealTimers();
  });

  function watch(destination = TOPIC): { signals: RealtimeSignal[]; subscription: Subscription } {
    const signals: RealtimeSignal[] = [];
    const subscription = realtime.watch([destination]).subscribe((signal) => signals.push(signal));
    return { signals, subscription };
  }

  async function pass(ms = 0): Promise<void> {
    await vi.advanceTimersByTimeAsync(ms);
    TestBed.tick();
  }

  async function answerToken(): Promise<void> {
    http.expectOne(CSRF_URL).flush({ headerName: 'X-CSRF', token: `t${String(++tokens)}` });
    await pass();
  }

  /** The network fails before the server answers anything. */
  async function failAttempt(): Promise<void> {
    http.expectOne(CSRF_URL).error(new ProgressEvent('error'));
    await pass();
  }

  async function connect(): Promise<ReturnType<typeof watch>> {
    const watching = watch();
    await answerToken();
    return watching;
  }

  /** An open connection that falls also asks who is playing. */
  async function drop(code = 1006): Promise<void> {
    broker.socket.close(code);
    await pass();
    http.expectOne(ME_URL).flush(ME);
    await pass();
  }

  const typesOf = (signals: readonly RealtimeSignal[]) => signals.map(({ type }) => type);

  it('reconnects by itself with a new CSRF token and subscribes again', async () => {
    const { signals } = await connect();
    await drop();
    expect(realtime.status()).toBe('lost');

    await pass(999);
    http.expectNone(CSRF_URL);
    await pass(1);
    expect(realtime.status()).toBe('reconnecting');
    await answerToken();

    expect(realtime.status()).toBe('connected');
    expect(broker.socket.sent[0].headers['X-CSRF']).toBe('t2');
    expect(broker.destinations).toEqual([TOPIC]);
    expect(typesOf(signals)).toEqual(['subscribed', 'closed', 'subscribed']);
  });

  it('doubles the wait after each failure, up to 30 s', async () => {
    await connect();
    await drop();
    for (const wait of [1_000, 2_000, 4_000, 8_000, 16_000, 30_000, 30_000]) {
      await pass(wait - 1);
      http.expectNone(CSRF_URL);
      await pass(1);
      await failAttempt();
    }

    expect(broker.sockets).toHaveLength(1);
  });

  it('spreads the attempts of different players over half of the wait', async () => {
    vi.mocked(Math.random).mockReturnValue(0);
    await connect();
    await drop();
    await pass(499);
    http.expectNone(CSRF_URL);
    await pass(1);

    http.expectOne(CSRF_URL);
  });

  it('only goes back to the short wait after a connection that lasted', async () => {
    await connect();
    await drop();
    await pass(1_000);
    await answerToken();
    await drop();
    await pass(1_999);
    http.expectNone(CSRF_URL);
    await pass(1);
    await answerToken();

    await pass(10_000);
    await drop();
    await pass(1_000);
    http.expectOne(CSRF_URL);
  });

  it('gives up an attempt without an answer and makes the next one', async () => {
    watch();
    const hanging = http.expectOne(CSRF_URL);
    await pass(10_000);
    expect(realtime.status()).toBe('lost');
    hanging.flush({ headerName: 'X-CSRF', token: 'late' });
    await pass();
    expect(broker.sockets).toEqual([]);

    await pass(1_000);
    await answerToken();
    expect(realtime.status()).toBe('connected');
  });

  it('keeps one attempt at a time', async () => {
    await connect();
    await drop();
    realtime.reconnect();
    realtime.reconnect();
    window.dispatchEvent(new Event('online'));
    await pass(5_000);
    await answerToken();
    await pass(5_000);

    http.expectNone(CSRF_URL);
    expect(broker.sockets).toHaveLength(2);
  });

  it.each([
    ['the network returns', () => window.dispatchEvent(new Event('online'))],
    ['the tab is shown again', () => document.dispatchEvent(new Event('visibilitychange'))],
  ])('does not wait when %s', async (_reason, happen) => {
    await connect();
    await drop();
    happen();

    await answerToken();
    expect(realtime.status()).toBe('connected');
  });

  it('ignores what an earlier connection still delivers', async () => {
    const { signals } = await connect();
    const old = broker.socket;
    const deliver = old.onmessage;
    const [id] = old.subscriptions.keys();
    await drop();
    await pass(1_000);
    await answerToken();
    const before = signals.length;
    deliver?.({
      data: `MESSAGE\ndestination:${TOPIC}\nsubscription:${id}\nmessage-id:m\n\n{}\0`,
    });
    old.onclose?.({ code: 1006, reason: '' });
    await pass();

    expect(signals).toHaveLength(before);
    expect(realtime.status()).toBe('connected');
  });

  it('stops trying when nobody watches anymore', async () => {
    const { subscription } = await connect();
    await drop();
    subscription.unsubscribe();
    await pass(60_000);
    window.dispatchEvent(new Event('online'));
    await pass();

    http.expectNone(CSRF_URL);
    expect(realtime.status()).toBe('idle');
    expect(vi.getTimerCount()).toBe(0);
  });

  it('keeps the wait for who watches again right after a refusal', async () => {
    const { subscription } = await connect();
    broker.socket.refuse('FORBIDDEN');
    await pass();
    http.expectOne(ME_URL).flush(ME);
    subscription.unsubscribe();
    watch();
    await pass(999);
    http.expectNone(CSRF_URL);
    await pass(1);

    http.expectOne(CSRF_URL);
  });

  it('stops when the session ended, which a refused handshake does not tell', async () => {
    await connect();
    await drop();
    await pass(1_000);
    http
      .expectOne(CSRF_URL)
      .flush({ code: 'UNAUTHENTICATED' }, { status: 401, statusText: 'Unauthorized' });
    await pass(60_000);

    expect(session.status()).toBe('anonymous');
    expect(realtime.status()).toBe('idle');
    http.expectNone(CSRF_URL);
    expect(vi.getTimerCount()).toBe(0);
  });

  it('does not reconnect during a logout, but does if it fails', async () => {
    await connect();
    const token = session.logout().catch(() => undefined);
    await pass();
    const logout = http.expectOne(LOGOUT_URL);
    broker.socket.close(1008);
    await pass(5_000);
    http.expectNone(CSRF_URL);

    logout.flush(null, { status: 503, statusText: 'Unavailable' });
    await token;
    await pass(1_000);
    await answerToken();
    expect(realtime.status()).toBe('connected');
  });
});
