import { AppHarness } from '../testing/app-harness';
import { FakeResizeObserver } from '../testing/canvas';
import { MATCH_ID, ME, RIVAL, ROOM_ID, matchOf, roomOf } from '../testing/fixtures';
import { RoomDetail } from './rooms-api';

const ROOM_URL = `/api/v1/rooms/${ROOM_ID}`;
const HISTORY_URL = '/api/v1/players/me/matches';
const NO_ROOMS = { items: [], page: 0, size: 20, totalItems: 0 };
const ME_READY = { ...ME, seat: 1, ready: true };
const RIVAL_READY = { ...RIVAL, seat: 2, ready: true };

describe('Lobby', () => {
  let app: AppHarness;

  beforeEach(() => {
    app = new AppHarness();
    app.signIn();
  });
  afterEach(() => app.destroy());

  async function openLobby(rooms: object = NO_ROOMS, history: object = NO_ROOMS): Promise<void> {
    await app.open('/salas');
    await app.answer('GET', '/api/v1/rooms', rooms);
    await app.answer('GET', HISTORY_URL, history);
  }

  async function openRoom(room: RoomDetail): Promise<void> {
    await app.open(`/salas/${ROOM_ID}`);
    await app.answerLive(ROOM_URL, room);
  }

  it('joins a public room from the list', async () => {
    await openLobby({
      items: [{ id: ROOM_ID, name: 'Sala da Bia', ownerName: 'Bia' }],
      page: 0,
      size: 20,
      totalItems: 1,
    });
    expect(app.text).toContain('Criada por Bia');

    app.find('[aria-label="Entrar na sala Sala da Bia"]').click();
    await app.answerCsrf();
    const join = await app.answer('POST', `${ROOM_URL}/join`, roomOf());

    expect(join.request.body).toEqual({});
    expect(app.path).toBe(`/salas/${ROOM_ID}`);
  });

  it('moves between the pages of the list', async () => {
    await openLobby({ items: [], page: 0, size: 20, totalItems: 21 });
    expect(app.text).toContain('Página 1 de 2');
    expect(app.button('Anterior').disabled).toBe(true);

    await app.click('Próxima');
    const next = await app.answer('GET', '/api/v1/rooms', { ...NO_ROOMS, page: 1, totalItems: 21 });

    expect(next.request.params.get('page')).toBe('1');
    expect(app.button('Próxima').disabled).toBe(true);
  });

  it('creates a private room and shows the invite link only to its owner', async () => {
    await openLobby();
    app.find<HTMLInputElement>('#room-name').value = 'Final';
    app.find<HTMLInputElement>('input[type=checkbox]').checked = true;
    await app.click('Criar sala');
    await app.answerCsrf();
    const room = roomOf({ visibility: 'PRIVATE', inviteExpiresAt: '2026-12-31T14:00:00Z' });
    const create = await app.answer('POST', '/api/v1/rooms', { ...room, inviteCode: 'q3v-Z0' });
    expect(create.request.body).toEqual({ name: 'Final', visibility: 'PRIVATE', mode: 'SINGLE' });

    // The next reads no longer bring the code.
    await app.answer('GET', ROOM_URL, room);
    const link = `${location.origin}/salas/${ROOM_ID}#convite=q3v-Z0`;
    expect(app.find<HTMLInputElement>('#invite').value).toBe(link);

    await app.click('Gerar novo convite');
    await app.answer('POST', `${ROOM_URL}/invite`, { ...room, version: 2, inviteCode: 'new' });
    expect(app.find<HTMLInputElement>('#invite').value).toContain('#convite=new');
  });

  it('points to the current room when the player is already in one', async () => {
    await openLobby();
    await app.click('Criar sala');
    await app.answerCsrf();
    app.refuse(await app.request('POST', '/api/v1/rooms'), 409, 'ALREADY_IN_ROOM', {
      roomId: ROOM_ID,
    });
    await app.settle();

    expect(app.find('[role=alert]').textContent).toContain('ALREADY_IN_ROOM');
    expect(app.find('.notice a').getAttribute('href')).toBe(`/salas/${ROOM_ID}`);
  });

  it('offers the way back to a match in progress', async () => {
    await openLobby(NO_ROOMS, { items: [{ matchId: MATCH_ID, phase: 'ROUND_INTERVAL' }] });

    expect(app.find('.notice a').getAttribute('href')).toBe(`/partidas/${MATCH_ID}`);
  });

  it('refuses a text that is not an invite link', async () => {
    await openLobby();
    app.find<HTMLInputElement>('#invite-link').value = 'https://example.com/';
    await app.click('Abrir convite');

    expect(app.find('#invite-error').textContent).toContain('não é um convite');
    expect(app.path).toBe('/salas');
  });

  it('joins a private room with the invite and removes the code from the address', async () => {
    await openLobby();
    app.find<HTMLInputElement>('#invite-link').value =
      `http://localhost/salas/${ROOM_ID}#convite=q3v-Z0`;
    await app.click('Abrir convite');
    app.refuse(await app.request('GET', ROOM_URL), 404, 'ROOM_NOT_FOUND');
    await app.settle();
    expect(app.text).toContain('Convite para jogar');

    await app.click('Entrar na sala');
    await app.answerCsrf();
    const room = roomOf({
      visibility: 'PRIVATE',
      ownerPlayerId: RIVAL.playerId,
      members: [
        { ...RIVAL, seat: 1, ready: false },
        { ...ME, seat: 2, ready: false },
      ],
    });
    const join = await app.answer('POST', `${ROOM_URL}/join`, room);

    expect(join.request.body).toEqual({ inviteCode: 'q3v-Z0' });
    expect(app.path).toBe(`/salas/${ROOM_ID}`);
    expect(app.page.querySelector('.invite')).toBeNull();
    expect(app.text).not.toContain('Iniciar partida');
  });

  it('shows the same answer for a private room without an invite', async () => {
    await app.open(`/salas/${ROOM_ID}`);
    app.refuse(await app.request('GET', ROOM_URL), 404, 'ROOM_NOT_FOUND');
    await app.settle();

    expect(app.text).toContain('Não foi possível abrir a sala');
    expect(app.text).not.toContain('Entrar na sala');
  });

  it('starts the match when both are ready and opens it from the answer', async () => {
    await openRoom(roomOf({ members: [{ ...ME_READY, ready: false }, RIVAL_READY] }));
    expect(app.button('Iniciar partida').disabled).toBe(true);

    await app.click('Estou pronto');
    const ready = await app.answer(
      'PUT',
      `${ROOM_URL}/ready`,
      roomOf({ version: 2, members: [ME_READY, RIVAL_READY] }),
    );
    expect(ready.request.body).toEqual({ ready: true });

    await app.click('Iniciar partida');
    await app.answer('POST', `${ROOM_URL}/start`, matchOf());

    expect(app.path).toBe(`/partidas/${MATCH_ID}`);
  });

  it('ignores a room older than the one on screen', async () => {
    await openRoom(roomOf({ version: 5, members: [ME_READY, RIVAL_READY] }));
    await app.click('Não estou pronto');
    await app.answer('PUT', `${ROOM_URL}/ready`, roomOf({ version: 4 }));

    expect(app.button('Iniciar partida').disabled).toBe(false);
  });

  it('gives the other player a link to the match, without leaving the room by itself', async () => {
    await openRoom(
      roomOf({
        status: 'IN_MATCH',
        ownerPlayerId: RIVAL.playerId,
        members: [
          { ...RIVAL_READY, seat: 1 },
          { ...ME_READY, seat: 2 },
        ],
      }),
    );
    await app.answer('GET', HISTORY_URL, { items: [{ matchId: MATCH_ID, phase: 'AIMING' }] });

    expect(app.path).toBe(`/salas/${ROOM_ID}`);
    expect(app.find('main a.primary').getAttribute('href')).toBe(`/partidas/${MATCH_ID}`);
  });

  describe('realtime', () => {
    const EVENTS = `/topic/rooms/${ROOM_ID}/events`;
    const member = (player: typeof ME | typeof RIVAL, seat: number, ready: boolean) => ({
      playerId: player.playerId,
      seat,
      ready,
    });
    const roomEvent = (type: string, roomVersion: number, members: object[], changes = {}) => ({
      schemaVersion: 1,
      type,
      roomId: ROOM_ID,
      roomVersion,
      serverTime: '2026-12-30T14:00:00Z',
      payload: { member: null, status: 'OPEN', ownerPlayerId: ME.playerId, members, ...changes },
    });
    const withRival = (version: number, ready = false) =>
      roomOf({
        version,
        members: [
          { ...ME_READY, ready: false },
          { ...RIVAL_READY, ready },
        ],
      });

    it('shows the other player joining and getting ready', async () => {
      await openRoom(roomOf());
      expect(app.broker.destinations).toEqual([EVENTS]);

      await app.publish(
        EVENTS,
        roomEvent('PLAYER_JOINED', 2, [member(ME, 1, false), member(RIVAL, 2, false)]),
      );
      // The event has no name, so the room is read again.
      await app.answer('GET', ROOM_URL, withRival(2));
      expect(app.text).toContain('Bia Não pronto');

      await app.publish(
        EVENTS,
        roomEvent('READY_CHANGED', 3, [member(ME, 1, false), member(RIVAL, 2, true)]),
        roomEvent('READY_CHANGED', 2, [member(ME, 1, false), member(RIVAL, 2, false)]),
      );
      expect(app.text).toContain('Bia Pronto');
      app.http.expectNone(ROOM_URL);
    });

    it.each([
      ['the owner changed', 2, { ownerPlayerId: RIVAL.playerId }],
      ['a version was skipped', 4, {}],
    ])('reads the room again when %s', async (_reason, version, changes) => {
      await openRoom(withRival(1));
      await app.publish(
        EVENTS,
        roomEvent('PLAYER_LEFT', version, [member(RIVAL, 2, false)], changes),
      );

      await app.answer('GET', ROOM_URL, withRival(version, true));
      expect(app.text).toContain('Bia Pronto');
    });

    it('takes the guest to the match when it starts', async () => {
      vi.stubGlobal('ResizeObserver', FakeResizeObserver);
      await openRoom(roomOf({ ownerPlayerId: RIVAL.playerId, members: [RIVAL_READY, ME_READY] }));
      await app.publish(EVENTS, {
        schemaVersion: 1,
        type: 'MATCH_STARTED',
        eventId: 'e-1',
        matchId: MATCH_ID,
        eventSeq: 1,
        stateVersion: 0,
        serverTime: '2026-12-30T14:00:00Z',
        payload: {},
      });

      expect(app.path).toBe(`/partidas/${MATCH_ID}`);
      await app.answerLiveAgain(`/api/v1/matches/${MATCH_ID}`, matchOf());
      // The same connection now serves only the match.
      expect(app.broker.sockets).toHaveLength(1);
      expect(app.broker.destinations).toEqual([
        `/topic/matches/${MATCH_ID}/events`,
        `/topic/matches/${MATCH_ID}/frames`,
      ]);
    });

    it('finds the match by REST when its event was lost before the subscription', async () => {
      await app.open(`/salas/${ROOM_ID}`);
      await app.answer('GET', ROOM_URL, withRival(1, true));
      await app.answerCsrf();
      await app.answer('GET', ROOM_URL, { ...withRival(2, true), status: 'IN_MATCH' });
      await app.answer('GET', HISTORY_URL, { items: [{ matchId: MATCH_ID, phase: 'AIMING' }] });

      expect(app.find('main a.primary').getAttribute('href')).toBe(`/partidas/${MATCH_ID}`);
    });

    it('reads once more after the subscription, which the server does not confirm', async () => {
      await openRoom(roomOf());
      const confirmation = await vi.waitFor(() => app.http.expectOne(ROOM_URL), { timeout: 2_500 });
      confirmation.flush(withRival(2));
      await app.settle();

      expect(app.text).toContain('Bia');
    });

    it('reconnects by itself and finds the match that started meanwhile', async () => {
      await openRoom(withRival(1, true));
      app.broker.socket.close(1006);
      await app.settle();
      await app.answer('GET', '/api/v1/auth/me', ME);
      expect(app.text).toContain('Estamos tentando reconectar');

      await app.answerCsrf('csrf-2');
      expect(app.broker.destinations).toEqual([EVENTS]);
      await app.answer('GET', ROOM_URL, { ...withRival(2, true), status: 'IN_MATCH' });
      await app.answer('GET', HISTORY_URL, { items: [{ matchId: MATCH_ID, phase: 'AIMING' }] });

      expect(app.find('main a.primary').getAttribute('href')).toBe(`/partidas/${MATCH_ID}`);
    });

    it('does not subscribe again to a room that refused this player', async () => {
      await openRoom(roomOf());
      app.broker.socket.refuse('FORBIDDEN');
      await app.settle();
      await app.answer('GET', '/api/v1/auth/me', ME);
      await app.answer('GET', ROOM_URL, roomOf({ version: 2, members: [RIVAL_READY] }));

      expect(app.button('Entrar na sala').disabled).toBe(false);
      await new Promise((resolve) => setTimeout(resolve, 1_100));
      expect(app.broker.sockets).toHaveLength(1);
    });

    it('does not subscribe a visitor, who would be refused', async () => {
      await app.open(`/salas/${ROOM_ID}`);
      await app.answer('GET', ROOM_URL, roomOf({ members: [{ ...RIVAL, seat: 1, ready: false }] }));

      expect(app.button('Entrar na sala').disabled).toBe(false);
      expect(app.page.querySelector('app-realtime-status')).toBeNull();
      expect(app.broker.sockets).toEqual([]);
    });
  });

  it('leaves the room', async () => {
    await openRoom(roomOf());
    await app.click('Sair da sala');
    await app.answer('DELETE', `${ROOM_URL}/members/me`, null);

    expect(app.path).toBe('/salas');
    await app.answer('GET', '/api/v1/rooms', NO_ROOMS);
    expect(app.text).not.toContain('Você já está em uma sala');
  });
});
