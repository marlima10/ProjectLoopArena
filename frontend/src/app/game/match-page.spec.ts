import { AppHarness } from '../testing/app-harness';
import { FakeResizeObserver } from '../testing/canvas';
import { MATCH_ID, ME, matchOf } from '../testing/fixtures';
import { ShotCommand } from './state/match-api';
import { MatchSnapshot } from './state/match-snapshot';

const MATCH_URL = `/api/v1/matches/${MATCH_ID}`;
const SHOTS_URL = `${MATCH_URL}/shots`;

describe('MatchPage', () => {
  let app: AppHarness;

  beforeEach(() => {
    vi.stubGlobal('ResizeObserver', FakeResizeObserver);
    vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(null);
    app = new AppHarness();
    app.signIn();
  });

  afterEach(() => {
    app.destroy();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  async function openMatch(changes: Partial<MatchSnapshot> = {}): Promise<void> {
    await app.open(`/partidas/${MATCH_ID}`);
    await app.answerLive(MATCH_URL, matchOf(changes));
  }

  /** Answers the read that is waiting, which comes from the page or from a command. */
  async function receive(changes: Partial<MatchSnapshot>): Promise<void> {
    await app.answer('GET', MATCH_URL, matchOf(changes));
  }

  async function enter(selector: string, value: string, event: string): Promise<void> {
    const box = app.find<HTMLInputElement>(selector);
    box.value = value;
    box.dispatchEvent(new Event(event));
    await app.settle();
  }

  const exactBox = (label: string) => `input[type=number][aria-label^="${label}"]`;
  const launchButton = () => app.find<HTMLButtonElement>('app-launch-controls button');
  const commandOf = (request: { request: { body: unknown } }) =>
    request.request.body as ShotCommand;

  it('shows the official score, turn, teams and time', async () => {
    await openMatch();

    expect(app.find('.red strong').textContent).toContain('5');
    expect(app.find('.blue strong').textContent).toContain('3');
    expect(app.find('.red').textContent).toContain('Marcelo');
    expect(app.find('.red').textContent).toContain('7 lançamentos restantes');
    expect(app.find('.turn').textContent).toBe('Sua vez, vermelho');
    expect(app.find('[role=timer]').textContent).toMatch(/00:4[45]/);
  });

  it('starts the turn with neutral values', async () => {
    await openMatch();

    const values = [...app.page.querySelectorAll<HTMLInputElement>('input[type=range]')].map(
      ({ id, value }) => [id, value],
    );
    expect(values).toEqual([
      ['lateralMm', '635'],
      ['depthMm', '125'],
      ['angleDeg', '0'],
      ['powerPct', '70'],
      ['spinDegPerSec', '0'],
    ]);
  });

  it('sends only the intent, with the CSRF token, a new commandId and the version on screen', async () => {
    await openMatch();
    await enter('#angleDeg', '-12.5', 'input');
    await enter(exactBox('Força'), '68.5004', 'change');
    await app.click('Lançar disco');
    const shot = await app.answer('POST', SHOTS_URL, { status: 'ACCEPTED', stateVersion: 5 });

    expect(shot.request.headers.get('X-CSRF-TOKEN')).toBe('csrf-1');
    expect(shot.request.body).toEqual({
      commandId: expect.stringMatching(/^[0-9a-f-]{36}$/) as string,
      expectedStateVersion: 4,
      position: { xMm: 125, yMm: 635 },
      angleDeg: -12.5,
      powerPct: 68.5,
      spinDegPerSec: 0,
    });

    // The accepted shot blocks another one until the official state moves on.
    expect(launchButton().getAttribute('aria-disabled')).toBe('true');
    await receive({ stateVersion: 5, phase: 'SIMULATING', discs: null, deadlineAt: null });
    expect(app.find('.turn').textContent).toBe('Lançamento em andamento');
    expect(app.find('.red strong').textContent).toContain('5');
  });

  it('converts the position for the player on the right', async () => {
    await openMatch({ redSide: 'RIGHT' });
    await enter('#depthMm', '100', 'input');
    await app.click('Lançar disco');

    expect(commandOf(await app.request('POST', SHOTS_URL)).position).toEqual({
      xMm: 2440,
      yMm: 635,
    });
  });

  it('keeps typed values inside the documented limits', async () => {
    await openMatch();
    const box = app.find<HTMLInputElement>(exactBox('Força'));
    await enter(exactBox('Força'), '500', 'change');
    expect(box.value).toBe('100');

    await enter(exactBox('Força'), '', 'change');
    expect(box.value).toBe('100');
  });

  it('repeats the same command after a lost answer', async () => {
    await openMatch();
    await app.click('Lançar disco');
    const lost = await app.request('POST', SHOTS_URL);
    lost.error(new ProgressEvent('error'));
    await app.settle();
    await receive({});
    expect(app.find('[role=alert]').textContent).toContain('não será contado duas vezes');
    expect(app.find<HTMLInputElement>('#angleDeg').disabled).toBe(true);

    await app.click('Enviar novamente');
    const repeated = await app.request('POST', SHOTS_URL);

    expect(repeated.request.body).toEqual(lost.request.body);
  });

  it('forgets an unanswered command when the official state has moved on', async () => {
    await openMatch();
    await app.click('Lançar disco');
    app.refuse(await app.request('POST', SHOTS_URL), 500, 'INTERNAL_ERROR');
    await app.settle();
    await receive({ stateVersion: 6, turnTeam: 'BLUE', deadlineAt: '2026-12-30T14:01:30Z' });

    expect(app.page.querySelector('[role=alert]')).toBeNull();
    expect(launchButton().textContent.trim()).toBe('Lançar disco');
    expect(launchButton().getAttribute('aria-disabled')).toBe('true');
  });

  it('shows a refusal and uses another commandId for the next attempt', async () => {
    await openMatch();
    await app.click('Lançar disco');
    const refused = await app.request('POST', SHOTS_URL);
    app.refuse(refused, 409, 'DISC_OVERLAP', { currentStateVersion: 4 });
    await app.settle();
    await receive({});
    expect(app.find('[role=alert]').textContent).toContain('DISC_OVERLAP');

    await app.click('Lançar disco');
    const next = await app.request('POST', SHOTS_URL);
    expect(commandOf(next).commandId).not.toBe(commandOf(refused).commandId);
  });

  it('warns about an occupied position without deciding for the server', async () => {
    await openMatch({ discs: [{ id: 'a', team: 'BLUE', xMm: 130, yMm: 640, angleDeg: 0 }] });

    expect(app.text).toContain('Há um disco nesta posição');
    expect(launchButton().getAttribute('aria-disabled')).toBe('false');
    expect(app.text).toContain('Azul: 130 mm e 640 mm');
  });

  it('returns to neutral values when a voided shot gives the turn back', async () => {
    await openMatch();
    await enter('#angleDeg', '20', 'input');
    await app.click('Lançar disco');
    await app.answer('POST', SHOTS_URL, { status: 'ACCEPTED', stateVersion: 5 });
    await receive({ stateVersion: 6, deadlineAt: '2026-12-30T14:01:10Z' });

    expect(app.find<HTMLInputElement>('#angleDeg').value).toBe('0');
    expect(app.find<HTMLInputElement>('#angleDeg').disabled).toBe(false);
  });

  it('blocks the controls during the turn of the opponent', async () => {
    await openMatch({ turnTeam: 'BLUE' });
    launchButton().click();
    await app.settle();

    expect(app.find('.turn').textContent).toBe('Vez do adversário, azul');
    expect(app.find<HTMLInputElement>('#powerPct').disabled).toBe(true);
    app.http.expectNone(SHOTS_URL);
  });

  it('marks the player as ready for the next round', async () => {
    const interval = {
      phase: 'ROUND_INTERVAL',
      turnTeam: null,
      roundReady: { RED: false, BLUE: false },
    } as const;
    await openMatch(interval);
    expect(app.text).toContain('Rodada 1 encerrada');

    await app.click('Estou pronto');
    const ready = await app.answer('PUT', `${MATCH_URL}/round-ready`, { phase: 'ROUND_INTERVAL' });
    expect(ready.request.body).toEqual({ roundNumber: 1 });

    await receive({ ...interval, stateVersion: 5, roundReady: { RED: true, BLUE: false } });
    expect(app.text).toContain('Aguardando o adversário');
  });

  it('asks before resigning and explains a resignation that waits for the shot', async () => {
    await openMatch({ phase: 'SIMULATING', discs: null, deadlineAt: null });
    await app.click('Desistir');
    await app.click('Continuar jogando');
    await app.click('Desistir');
    await app.click('Confirmar desistência');
    await app.answer('POST', `${MATCH_URL}/resign`, { phase: 'SIMULATING' });

    expect(app.text).toContain('Ela vale quando o lançamento terminar');
  });

  it.each([
    [{ winnerTeam: 'RED', endReason: 'ROUNDS_WON' }, 'Você venceu a partida!'],
    [
      { winnerTeam: 'BLUE', endReason: 'RESIGNED' },
      'Azul venceu a partida A partida terminou por desistência.',
    ],
    [{ winnerTeam: 'BLUE', endReason: 'DISCONNECTED' }, 'Um jogador ficou ausente'],
    [
      { winnerTeam: null, endReason: 'DISCONNECTED' },
      'Partida sem vencedor Os dois jogadores ficaram ausentes',
    ],
    [{ winnerTeam: null, endReason: 'PHYSICS_FAILURE' }, 'A simulação falhou duas vezes'],
  ] as const)('shows the official result %o', async (result, text) => {
    await app.open(`/partidas/${MATCH_ID}`);
    await receive({ ...result, phase: 'FINISHED', turnTeam: null, deadlineAt: null });

    expect(app.text).toContain(text);
    expect(app.page.querySelector('app-launch-controls')).toBeNull();
    expect(app.find('[role=timer]').textContent).toBe('--:--');
  });

  it.each([
    ['RECOVERING', 'está retomando o lançamento'],
    ['FAILED_RECOVERY', 'A partida está parada'],
  ] as const)('reports the simulation status %s', async (status, text) => {
    await openMatch({
      phase: 'SIMULATING',
      discs: null,
      deadlineAt: null,
      simulation: { status, checkpoint: { discs: [] } },
    });

    expect(app.find('.overlay').textContent).toContain(text);
  });

  it('keeps the last official state while the server does not answer', async () => {
    await openMatch({ phase: 'ROUND_INTERVAL', roundReady: { RED: false, BLUE: false } });
    await app.click('Estou pronto');
    await app.answer('PUT', `${MATCH_URL}/round-ready`, { phase: 'ROUND_INTERVAL' });
    (await app.request('GET', MATCH_URL)).error(new ProgressEvent('error'));
    await app.settle();

    expect(app.text).toContain('A partida será atualizada assim que houver resposta');
    expect(app.find('.red strong').textContent).toContain('5');
  });

  it('explains a match the player cannot open', async () => {
    await app.open(`/partidas/${MATCH_ID}`);
    app.refuse(await app.request('GET', MATCH_URL), 404, 'MATCH_NOT_FOUND');
    await app.settle();

    expect(app.text).toContain('Não foi possível abrir a partida');
  });

  describe('realtime', () => {
    const EVENTS = `/topic/matches/${MATCH_ID}/events`;
    const FRAMES = `/topic/matches/${MATCH_ID}/frames`;
    const DISC = { id: 'd1', team: 'RED', xMm: 300, yMm: 635, angleDeg: 0 } as const;
    const SIMULATING = {
      phase: 'SIMULATING',
      stateVersion: 5,
      lastEventSeq: 8,
      shotId: 'shot-1',
      deadlineAt: null,
      discs: null,
      simulation: { status: 'RUNNING', checkpoint: { discs: [DISC] } },
    } as const;
    const envelope = { schemaVersion: 1, matchId: MATCH_ID, serverTime: '2026-12-30T14:00:00Z' };
    const durable = (eventSeq: number, stateVersion: number, type: string, payload: object) => ({
      ...envelope,
      type,
      eventId: `e-${String(eventSeq)}`,
      eventSeq,
      stateVersion,
      payload,
    });
    const notice = (type: string, payload: object) => ({ ...envelope, type, payload });
    const frame = (frameSeq: number, xMm: number) => ({
      ...envelope,
      type: 'GAME_STATE_UPDATED',
      shotId: 'shot-1',
      stateVersion: 5,
      frameSeq,
      tick: frameSeq * 9,
      discs: [{ ...DISC, xMm }],
    });
    const shotStarted = durable(8, 5, 'SHOT_STARTED', {
      shotId: 'shot-1',
      team: 'RED',
      attempt: 2,
    });
    const settled = durable(9, 6, 'SHOT_SETTLED', {
      shotId: 'shot-1',
      discs: [{ ...DISC, xMm: 1840 }],
      score: { RED: 10, BLUE: 3 },
    });
    const blueTurn = durable(10, 6, 'TURN_STARTED', {
      team: 'BLUE',
      deadlineAt: '2026-12-30T14:00:45Z',
      shotLimitPerTeam: 8,
    });

    it('opens one connection with the CSRF token and the two destinations of the match', async () => {
      await openMatch();

      expect(app.broker.socket.url).toBe('ws://localhost:3000/ws');
      expect(app.broker.socket.sent[0]).toMatchObject({
        command: 'CONNECT',
        headers: { 'X-CSRF-TOKEN': 'csrf-1', 'heart-beat': '10000,10000' },
      });
      expect(app.broker.destinations).toEqual([EVENTS, FRAMES]);
      expect(app.text).toContain('Conectado em tempo real');
    });

    it('shows a whole shot without reading the match again', async () => {
      await openMatch();
      await app.publish(EVENTS, shotStarted);
      await app.publish(FRAMES, frame(1, 400));
      expect(app.find('.turn').textContent).toBe('Lançamento em andamento');
      expect(app.find('.red strong').textContent).toContain('5');
      expect(app.find('[role=timer]').textContent).toBe('--:--');
      expect(app.page.querySelector('.overlay')).toBeNull();

      await app.publish(EVENTS, settled, blueTurn);
      expect(app.find('.red strong').textContent).toContain('10');
      expect(app.find('.turn').textContent).toBe('Vez do adversário, azul');
      expect(app.text).toContain('Vermelho: 1840 mm e 635 mm');
      app.http.expectNone(MATCH_URL);
    });

    it('applies the events that arrive while the snapshot is being read', async () => {
      await app.open(`/partidas/${MATCH_ID}`);
      await receive({});
      await app.answerCsrf();
      const pending = await app.request('GET', MATCH_URL);
      await app.publish(EVENTS, settled, blueTurn);
      expect(app.text).toContain('Atualizando o estado oficial');
      pending.flush(matchOf(SIMULATING));
      await app.settle();

      expect(app.find('.red strong').textContent).toContain('10');
      expect(app.text).toContain('Conectado em tempo real');
    });

    it('asks for the events that are missing', async () => {
      await openMatch();
      await app.publish(EVENTS, blueTurn);
      expect(app.find('.turn').textContent).toBe('Sua vez, vermelho');

      const page = await app.answer('GET', `${MATCH_URL}/events`, {
        items: [shotStarted, settled],
        lastEventSeq: 10,
      });
      expect(page.request.params.toString()).toBe('afterSeq=7&limit=100');
      expect(app.find('.turn').textContent).toBe('Vez do adversário, azul');
      expect(app.find('.red strong').textContent).toContain('10');
      app.http.expectNone(MATCH_URL);
    });

    it('recovers a shot whose answer and events were lost, without sending it again', async () => {
      await openMatch();
      await app.click('Lançar disco');
      const shot = await app.request('POST', SHOTS_URL);
      app.broker.socket.close(1006);
      shot.error(new ProgressEvent('error'));
      await app.settle();
      await app.answer('GET', '/api/v1/auth/me', ME);
      // This read was answered before the server handled the shot.
      await receive({});
      expect(app.button('Enviar novamente').getAttribute('aria-disabled')).toBe('false');

      // No click: the connection returns by itself.
      await app.answerCsrf('csrf-2');
      await receive({
        stateVersion: 6,
        lastEventSeq: 10,
        turnTeam: 'BLUE',
        score: { RED: 10, BLUE: 3 },
      });

      expect(app.text).toContain('Conectado em tempo real');
      expect(app.find('.red strong').textContent).toContain('10');
      expect(launchButton().textContent.trim()).toBe('Lançar disco');
      app.http.expectNone(SHOTS_URL);
    });

    it('finds the last event by REST when it was lost before the subscription', async () => {
      await openMatch();
      const confirmation = await vi.waitFor(() => app.http.expectOne(MATCH_URL), {
        timeout: 2_500,
      });
      confirmation.flush(matchOf({ stateVersion: 6, lastEventSeq: 10, turnTeam: 'BLUE' }));
      await app.settle();

      expect(app.find('.turn').textContent).toBe('Vez do adversário, azul');
    });

    it('keeps the aim of the player when the same turn is read again', async () => {
      await openMatch();
      await enter('#angleDeg', '20', 'input');
      await app.publish(EVENTS, notice('MATCH_RECOVERING', { shotId: 'x', status: 'RECOVERING' }));
      await receive({});

      expect(app.find<HTMLInputElement>('#angleDeg').value).toBe('20');
    });

    it('says that the positions are late and asks for the official state', async () => {
      await openMatch(SIMULATING);
      expect(app.page.querySelector('.overlay')).toBeNull();
      const late = await vi.waitFor(() => app.http.expectOne(MATCH_URL), { timeout: 2_000 });
      await app.settle();
      expect(app.find('.overlay').textContent).toContain('estão atrasadas');

      late.flush(
        matchOf({ ...SIMULATING, simulation: { ...SIMULATING.simulation, status: 'RECOVERING' } }),
      );
      await app.settle();
      expect(app.find('.overlay').textContent).toContain('está retomando o lançamento');
    });

    it('warns about the absence of the opponent until they return', async () => {
      await openMatch();
      await app.publish(
        EVENTS,
        notice('PLAYER_DISCONNECTED', {
          playerId: 'player-rival',
          graceDeadlineAt: '2026-12-30T14:01:00Z',
        }),
      );
      expect(app.find('.absence').textContent).toContain('Bia está sem conexão');
      expect(app.find('.absence [role=timer]').textContent).toMatch(/0(1:00|0:59)/);

      await app.publish(EVENTS, notice('PLAYER_RECONNECTED', { playerId: 'player-rival' }));
      expect(app.page.querySelector('.absence')).toBeNull();
    });

    it('tells that the connection was lost and reconnects at once when asked', async () => {
      await openMatch();
      app.broker.socket.close(1001);
      await app.settle();
      await app.answer('GET', '/api/v1/auth/me', ME);
      expect(app.find('[role=alert]').textContent).toContain('A conexão em tempo real caiu');
      expect(app.find('.red strong').textContent).toContain('5');

      await app.click('Reconectar agora');
      await app.answerCsrf('csrf-2');
      await receive({ stateVersion: 9, lastEventSeq: 20, score: { RED: 2, BLUE: 1 } });

      expect(app.broker.sockets).toHaveLength(2);
      expect(app.broker.socket.sent[0].headers['X-CSRF-TOKEN']).toBe('csrf-2');
      expect(app.broker.destinations).toEqual([EVENTS, FRAMES]);
      expect(app.find('.red strong').textContent).toContain('2');
      expect(app.text).toContain('Conectado em tempo real');
    });

    it('renews a refused CSRF token once', async () => {
      app.broker.refusals.push('CSRF_INVALID');
      await app.open(`/partidas/${MATCH_ID}`);
      await receive({});
      await app.answerCsrf('old');
      await app.answerCsrf('new');
      await receive({});

      expect(app.broker.sockets.map(({ sent }) => sent[0].headers['X-CSRF-TOKEN'])).toEqual([
        'old',
        'new',
      ]);
      expect(app.text).toContain('Conectado em tempo real');
    });

    it('goes to the login notice when the server ended the session', async () => {
      await openMatch();
      app.broker.socket.close(1008);
      await app.settle();
      app.refuse(await app.request('GET', '/api/v1/auth/me'), 401, 'UNAUTHENTICATED');
      await app.settle();

      expect(app.path).toBe('/?login=expired');
    });

    it('explains a match whose subscription was refused', async () => {
      await openMatch();
      app.broker.socket.refuse('FORBIDDEN');
      await app.settle();
      app.refuse(await app.request('GET', MATCH_URL), 404, 'MATCH_NOT_FOUND');
      await app.settle();

      expect(app.text).toContain('Não foi possível abrir a partida');
    });

    it('closes the connection on logout, without calling it an expired session', async () => {
      await openMatch();
      await app.click('Sair');
      const logout = await app.request('POST', '/api/v1/auth/logout');
      // The server closes the connections of the session before it answers.
      app.broker.socket.close(1008);
      logout.flush(null);
      await app.settle();

      expect(app.path).toBe('/');
      expect(app.broker.destinations).toEqual([]);
      app.http.expectNone('/api/v1/auth/me');
    });

    it('cancels the subscriptions when the player leaves the page', async () => {
      await openMatch();
      await app.open('/perfil');

      expect(app.broker.destinations).toEqual([]);
      expect(app.broker.socket.sent.map(({ command }) => command)).toEqual([
        'CONNECT',
        'SUBSCRIBE',
        'SUBSCRIBE',
        'UNSUBSCRIBE',
        'UNSUBSCRIBE',
      ]);
    });

    it('stops listening when the match ends', async () => {
      await openMatch();
      await app.publish(
        EVENTS,
        durable(8, 5, 'MATCH_FINISHED', {
          winnerTeam: 'RED',
          endReason: 'RESIGNED',
          roundWins: { RED: 0, BLUE: 1 },
        }),
      );

      expect(app.text).toContain('Você venceu a partida!');
      expect(app.broker.destinations).toEqual([]);
    });
  });
});
