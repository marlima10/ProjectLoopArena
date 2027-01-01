import { AppHarness } from '../testing/app-harness';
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
    await app.answer('GET', ROOM_URL, room);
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
    await app.answerCsrf();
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
    await app.answerCsrf();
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

  it('leaves the room', async () => {
    await openRoom(roomOf());
    await app.click('Sair da sala');
    await app.answerCsrf();
    await app.answer('DELETE', `${ROOM_URL}/members/me`, null);

    expect(app.path).toBe('/salas');
    await app.answer('GET', '/api/v1/rooms', NO_ROOMS);
    expect(app.text).not.toContain('Você já está em uma sala');
  });
});
