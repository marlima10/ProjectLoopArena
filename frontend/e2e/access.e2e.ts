import { randomUUID } from 'node:crypto';
import type { APIResponse, Page } from '@playwright/test';
import { expect, expectSameOfficialState, test } from './support/arena';
import type { Player } from './support/player';

test('a sala privada não aparece para visitante nem para terceiro', async ({ arena }) => {
  const [owner, outsider] = await Promise.all([arena.signIn('dono'), arena.signIn('terceiro')]);
  const { roomId } = await arena.createPrivateRoom(owner);
  const visitor = await arena.openPage();

  expect((await visitor.request.get(`/api/v1/rooms/${roomId}`)).status()).toBe(401);
  await visitor.goto(`/salas/${roomId}`);
  await expect(visitor.getByRole('link', { name: 'Entrar para jogar' })).toBeVisible();

  await expectSameRefusal('ROOM_NOT_FOUND', (id) => outsider.get(`/rooms/${id}`), roomId);
  for (const body of [{}, { inviteCode: 'convite-errado-00000000' }]) {
    await expectSameRefusal(
      'ROOM_NOT_FOUND',
      (id) => outsider.send('POST', `/rooms/${id}/join`, body),
      roomId,
    );
  }
  const { items } = await outsider.read<{ items: { id: string }[] }>('/rooms?size=50');
  expect(items.map(({ id }) => id)).not.toContain(roomId);
  await outsider.page.goto(`/salas/${roomId}`);
  await expect(
    outsider.page.getByRole('heading', { name: 'Não foi possível abrir a sala' }),
  ).toBeVisible();
  await expect(outsider.page.getByText('Sala E2E')).toHaveCount(0);

  const members = await owner.read<{ members: unknown[] }>(`/rooms/${roomId}`);
  expect(members.members).toHaveLength(1);
});

test('a partida não é lida, jogada nem acompanhada por quem está fora dela', async ({ arena }) => {
  const outsider = await arena.signIn('terceiro');
  const visitor = await arena.openPage();
  await visitor.goto('/');
  const duel = await arena.openDuel();
  const { matchId, starter, second } = duel;
  const shot = {
    commandId: randomUUID(),
    expectedStateVersion: 0,
    position: { xMm: 125, yMm: 635 },
    angleDeg: 0,
    powerPct: 50,
    spinDegPerSec: 0,
  };

  for (const path of ['', '/events', `/shots/${randomUUID()}`]) {
    expect((await visitor.request.get(`/api/v1/matches/${matchId}${path}`)).status()).toBe(401);
    await expectSameRefusal(
      'MATCH_NOT_FOUND',
      (id) => outsider.get(`/matches/${id}${path}`),
      matchId,
    );
  }
  for (const [path, body] of [
    ['/shots', shot],
    ['/resign', undefined],
  ] as const) {
    await expectSameRefusal(
      'MATCH_NOT_FOUND',
      (id) => outsider.send('POST', `/matches/${id}${path}`, body),
      matchId,
    );
  }

  const destinations = ['events', 'frames'].map((name) => `/topic/matches/${matchId}/${name}`);
  for (const destination of destinations) {
    expect(await firstAnswer(outsider, destination)).toBe('ERROR FORBIDDEN');
  }
  expect(await handshake(visitor)).toBe('refused');
  // The same request by a participant works, so the refusals above are not a mistake of the test.
  const allowed = firstAnswer(second, destinations[0]);
  await starter.launch();
  expect(await allowed).toBe('MESSAGE');

  await visitor.goto(`/partidas/${matchId}`);
  await expect(visitor.getByRole('link', { name: 'Entrar para jogar' })).toBeVisible();
  await outsider.page.goto(`/partidas/${matchId}`);
  await expect(
    outsider.page.getByRole('heading', { name: 'Não foi possível abrir a partida' }),
  ).toBeVisible();
  await expect(outsider.page.locator('canvas')).toHaveCount(0);
  expect(outsider.transport.delivered).toEqual([]);

  const match = await expectSameOfficialState(duel, second);
  expect(match.discs).toHaveLength(1);
});

/** A private resource and one that does not exist have to get the same answer. */
async function expectSameRefusal(
  code: string,
  request: (id: string) => Promise<APIResponse>,
  id: string,
): Promise<void> {
  const [refused, missing] = [await request(id), await request(randomUUID())];
  expect(refused.status()).toBe(404);
  const problem = (await refused.json()) as { code: string; instance?: string };
  expect(problem.code).toBe(code);
  expect(missing.status()).toBe(404);
  expect({ ...problem, instance: '' }).toEqual({
    ...((await missing.json()) as object),
    instance: '',
  });
}

/** Subscribes with the session of this player, without the interface, and tells what comes back first. */
async function firstAnswer(player: Player, destination: string): Promise<string> {
  return player.page.evaluate(
    ({ destination, csrf }) =>
      new Promise<string>((resolve, reject) => {
        const socket = new WebSocket(`ws://${location.host}/ws`, 'v12.stomp');
        const limit = setTimeout(() => finish('SILENCE'), 20_000);
        const finish = (answer: string) => {
          clearTimeout(limit);
          socket.close();
          resolve(answer);
        };
        socket.onerror = () => reject(new Error('O WebSocket não abriu.'));
        socket.onopen = () =>
          socket.send(
            `CONNECT\naccept-version:1.2\nhost:localhost\n${csrf.headerName}:${csrf.token}\n\n\0`,
          );
        socket.onmessage = ({ data }: MessageEvent<string>) => {
          if (data.startsWith('CONNECTED')) {
            socket.send(`SUBSCRIBE\nid:0\ndestination:${destination}\n\n\0`);
          } else if (data.startsWith('ERROR')) {
            finish(`ERROR ${/^message:(.*)$/m.exec(data)?.[1] ?? ''}`);
          } else if (data.startsWith('MESSAGE')) {
            finish('MESSAGE');
          }
        };
      }),
    { destination, csrf: await player.csrf() },
  );
}

function handshake(page: Page): Promise<string> {
  return page.evaluate(
    () =>
      new Promise<string>((resolve) => {
        const socket = new WebSocket(`ws://${location.host}/ws`, 'v12.stomp');
        socket.onopen = () => resolve('accepted');
        socket.onerror = () => resolve('refused');
      }),
  );
}
