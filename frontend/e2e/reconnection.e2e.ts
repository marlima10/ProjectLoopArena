import { expect, expectSameOfficialState, test } from './support/arena';
import { UncertainDelivery } from './support/uncertain-delivery';

const INTERRUPTED = 'A conexão em tempo real caiu.';

for (const moment of ['durante o', 'depois do'] as const) {
  test(`quem perde a rede e volta ${moment} lançamento recupera o estado oficial`, async ({
    arena,
  }) => {
    const duel = await arena.openDuel();
    const { matchId, starter, second: absent, teamOf } = duel;
    // Full power keeps the disc moving for some seconds.
    await starter.set('Força', moment === 'durante o' ? 100 : 68.5);
    const { answer } = await starter.launch();
    await expect.poll(() => absent.transport.framesOf(answer.shotId)).toBeGreaterThan(0);

    await absent.transport.interrupt();
    await expect(absent.page.getByText(INTERRUPTED)).toBeVisible();
    await expect(starter.page.getByText(`${absent.username} está sem conexão`)).toBeVisible();
    if (moment === 'depois do') {
      await expect(starter.page.getByText('Vez do adversário')).toBeVisible();
      await expect(absent.page.getByText('Lançamento em andamento')).toBeVisible();
      expect(absent.transport.events('SHOT_SETTLED')).toHaveLength(0);
    }
    const framesBefore = absent.transport.framesOf(answer.shotId);
    await absent.transport.restore();

    await expect(absent.page.getByText('Conectado em tempo real')).toBeVisible();
    await expect(starter.page.getByText(`${absent.username} está sem conexão`)).toBeHidden();
    const match = await expectSameOfficialState(duel, absent);
    if (moment === 'durante o') {
      expect(absent.transport.framesOf(answer.shotId)).toBeGreaterThan(framesBefore);
    }
    expect(match).toMatchObject({ phase: 'AIMING', endReason: null, winnerTeam: null });
    expect(match.shotsUsed[teamOf(starter)]).toBe(1);

    // The match goes on: the command of who came back is made for the official version.
    await absent.set('Posição lateral', 300);
    const reply = await absent.launch();
    expect(reply.status).toBe(202);
    expect(reply.command.expectedStateVersion).toBe(match.stateVersion);
    const next = await expectSameOfficialState(duel, starter);
    expect(next.stateVersion).toBeGreaterThan(match.stateVersion);
    expect((await starter.officialMatch(matchId)).endReason).toBeNull();
  });
}

for (const moment of ['durante o', 'depois do'] as const) {
  test(`o comando sem resposta reenviado ${moment} lançamento não duplica`, async ({ arena }) => {
    const duel = await arena.openDuel();
    const { matchId, starter, second, teamOf } = duel;
    await starter.set('Força', moment === 'durante o' ? 100 : 68.5);
    const delivery = await UncertainDelivery.prepare(starter, matchId);

    await starter.launchButton.click();
    await expect(starter.resendButton).toBeVisible();
    await expect(
      starter.page.getByText('O servidor não confirmou o lançamento. Envie novamente'),
    ).toBeVisible();
    if (moment === 'depois do') {
      await second.waitForTurn(teamOf(second));
    } else {
      await expect(second.page.getByText('Lançamento em andamento')).toBeVisible();
    }
    await starter.resendButton.click();
    await expect.poll(() => delivery.answers.length).toBe(2);

    const [first, repeated] = delivery.answers;
    expect(first.status).toBe(202);
    expect(repeated.status).toBe(200);
    expect(repeated.command).toEqual(first.command);
    expect(repeated.answer.commandId).toBe(first.command.commandId);
    expect(repeated.answer.shotId).toBe(first.answer.shotId);
    expect(repeated.answer.status).toBe(moment === 'durante o' ? 'ACCEPTED' : 'SETTLED');

    await delivery.restore();
    const match = await expectSameOfficialState(duel, second);
    expect(match.shotsUsed[teamOf(starter)]).toBe(1);
    expect(match.discs).toHaveLength(1);
    await expect(starter.resendButton).toBeHidden();

    const { items } = await starter.read<{ items: { type: string; eventSeq: number }[] }>(
      `/matches/${matchId}/events?afterSeq=3`,
    );
    expect(items.map(({ type }) => type)).toEqual(['SHOT_STARTED', 'SHOT_SETTLED', 'TURN_STARTED']);
    for (const { transport } of [starter, second]) {
      expect(transport.events('SHOT_STARTED')).toHaveLength(1);
      expect(transport.events('SHOT_SETTLED')).toHaveLength(1);
    }
  });
}
