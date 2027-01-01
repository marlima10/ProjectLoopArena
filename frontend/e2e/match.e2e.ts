import { type Duel, expect, expectSameOfficialState, test } from './support/arena';
import type { Player } from './support/player';

const LAUNCH_VALUES = ['Posição lateral', 'Distância da borda', 'Ângulo', 'Força', 'Giro inicial'];

test('dono e convidado criam, entram, ficam prontos e começam no mesmo estado', async ({
  arena,
}) => {
  const duel = await arena.openDuel();

  const match = await expectSameOfficialState(duel, duel.starter);

  expect(match).toMatchObject({
    stateVersion: 0,
    phase: 'AIMING',
    roundNumber: 1,
    score: { RED: 0, BLUE: 0 },
    shotsUsed: { RED: 0, BLUE: 0 },
    discs: [],
  });
  expect(duel.teamOf(duel.owner)).toBe('RED');
  const cookies = await Promise.all(
    [duel.owner, duel.guest].map(({ page }) => page.context().cookies()),
  );
  const sessions = cookies.map((jar) => jar.find(({ name }) => /session/i.test(name))?.value);
  // Compared as booleans, so a failure never prints a cookie.
  expect(sessions.every(Boolean)).toBe(true);
  expect(sessions[0] !== sessions[1]).toBe(true);
});

test('lançamentos dos dois jogadores dão a mesma versão, mesa e placar aos dois', async ({
  arena,
}) => {
  const duel = await arena.openDuel();
  const { starter, second, teamOf } = duel;

  // Example of docs/API_REST.md: from the middle with 68.5%, the disc stops on the center of the target.
  await starter.set('Força', 68.5);
  const first = await starter.launch();
  expect(first.status).toBe(202);
  const afterFirst = await expectSameOfficialState(duel, second);
  expect(afterFirst.score[teamOf(starter)]).toBe(5);
  expect(afterFirst.score[teamOf(second)]).toBe(0);

  // 215 mm away from the axis of the target, the edge of the disc is 180 mm from the center: 3 points.
  await second.set('Força', 68.5);
  await second.set('Posição lateral', 420);
  const reply = await second.launch();
  expect(reply.command.expectedStateVersion).toBe(afterFirst.stateVersion);
  const afterSecond = await expectSameOfficialState(duel, starter);
  expect(afterSecond.score[teamOf(starter)]).toBe(5);
  expect(afterSecond.score[teamOf(second)]).toBe(3);
  expect(afterSecond.discs).toHaveLength(2);

  for (const { transport } of [starter, second]) {
    const results = transport.events('SHOT_SETTLED');
    expect(results.map(({ stateVersion }) => stateVersion)).toEqual([
      afterFirst.stateVersion,
      afterSecond.stateVersion,
    ]);
    expect(results.at(-1)?.payload).toMatchObject({
      discs: afterSecond.discs,
      score: afterSecond.score,
    });
    expect(transport.framesOf(first.answer.shotId)).toBeGreaterThan(0);
  }
});

test('o turno começa neutro e a mira é só uma linha de 250 mm para quem joga', async ({
  arena,
}) => {
  const duel = await arena.openDuel();
  const { starter, second } = duel;

  const neutral = ['635', '125', '0', '70', '0'];
  for (const [index, label] of LAUNCH_VALUES.entries()) {
    await expect(starter.exact(label)).toHaveValue(neutral[index]);
    await expect(second.exact(label)).toBeDisabled();
  }
  await expect(starter.page.getByRole('button', { name: /mirar|centro|prever/i })).toHaveCount(0);

  const ownLine = await aimLineMm(duel, starter);
  expect(ownLine.length).toBeGreaterThan(0);
  expect(Math.max(...ownLine)).toBeGreaterThan(230);
  expect(Math.max(...ownLine)).toBeLessThanOrEqual(260);
  expect(await aimLineMm(duel, second)).toEqual([]);
});

test('a desistência mostra o mesmo resultado aos dois e devolve a sala', async ({ arena }) => {
  const { owner, guest } = await arena.openDuel();

  await guest.page.getByRole('button', { name: 'Desistir' }).click();
  await guest.page.getByRole('button', { name: 'Confirmar desistência' }).click();

  await expect(owner.page.getByRole('heading', { name: 'Você venceu a partida!' })).toBeVisible();
  await expect(
    guest.page.getByRole('heading', { name: 'Vermelho venceu a partida' }),
  ).toBeVisible();
  for (const { page } of [owner, guest]) {
    await expect(page.getByText('A partida terminou por desistência.')).toBeVisible();
    await page.getByRole('link', { name: 'Voltar para a sala' }).click();
    await expect(page.getByRole('button', { name: 'Estou pronto' })).toBeVisible();
  }
});

/** Distances, from the neutral disc to the other side of the table, where the canvas has the color of the line. */
async function aimLineMm(duel: Duel, player: Player): Promise<number[]> {
  const { redSide, turnTeam } = await player.officialMatch(duel.matchId);
  const fromLeft = (turnTeam === 'RED') === (redSide === 'LEFT');
  return player.page.locator('canvas').evaluate((canvas: HTMLCanvasElement, left) => {
    const [viewWidthMm, offsetMm, tableWidthMm] = [2780, 120, 2540];
    const scale = canvas.width / viewWidthMm;
    const isLine = (distance: number) => {
      const fromEdge = 125 + distance;
      const xMm = left ? fromEdge : tableWidthMm - fromEdge;
      const pixel = canvas
        .getContext('2d')
        ?.getImageData(
          Math.round((xMm + offsetMm) * scale),
          Math.round((635 + offsetMm) * scale),
          1,
          1,
        );
      // #313e50. The tolerance leaves out #525962, of the text at the edges.
      return [0x31, 0x3e, 0x50].every((value, i) => Math.abs((pixel?.data[i] ?? 0) - value) < 25);
    };
    return Array.from({ length: 230 }, (_, step) => 60 + step * 10).filter(isLine);
  }, fromLeft);
}
