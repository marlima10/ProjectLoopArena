import { devices, type Locator, type Page } from '@playwright/test';
import { expect, expectSameOfficialState, test } from './support/arena';
import type { Player } from './support/player';

const FINGER_REST_MS = 200;
const VIEW = { widthMm: 2780, offsetMm: 120, tableWidthMm: 2540 };

test('uma partida com teclado de um lado e toque em tela pequena do outro', async ({ arena }) => {
  const { viewport, userAgent, deviceScaleFactor, isMobile, hasTouch } = devices['Pixel 7'];
  const duel = await arena.openDuel({
    viewport,
    userAgent,
    deviceScaleFactor,
    isMobile,
    hasTouch,
  });
  const { owner: keyboard, guest: touch, starter, second } = duel;
  await expectNoSidewaysScroll(touch.page);

  const play = (player: Player) =>
    player === keyboard ? launchByKeyboard(player) : launchByTouch(player, duel.matchId);
  await play(starter);
  await expectSameOfficialState(duel, second);
  await play(second);
  const match = await expectSameOfficialState(duel, starter);

  expect(match.shotsUsed).toEqual({ RED: 1, BLUE: 1 });
  expect(match.score[duel.teamOf(keyboard)]).toBe(5);
  await expectNoSidewaysScroll(touch.page);
});

/** Only keys, from the top of the page: Tab to reach each control, arrows to change it and Enter to launch. */
async function launchByKeyboard(player: Player): Promise<void> {
  const { page } = player;
  await page.locator('#content').focus();
  await tabTo(page, page.getByRole('slider', { name: 'Ângulo' }));
  await page.keyboard.press('ArrowRight');
  await expect(player.exact('Ângulo')).toHaveValue('0.5');
  await page.keyboard.press('ArrowLeft');
  await expect(player.exact('Ângulo')).toHaveValue('0');
  await tabTo(page, page.getByRole('slider', { name: 'Força' }));
  for (let step = 0; step < 3; step++) {
    await page.keyboard.press('ArrowLeft');
  }
  await expect(player.exact('Força')).toHaveValue('68.5');
  await tabTo(page, player.launchButton);
  const { command, status } = await player.launch(() => page.keyboard.press('Enter'));
  expect(status).toBe(202);
  expect(command).toMatchObject({ angleDeg: 0, powerPct: 68.5, spinDegPerSec: 0 });
}

/** A tap places the disc, a drag aims without launching and the button launches. */
async function launchByTouch(player: Player, matchId: string): Promise<void> {
  const { page } = player;
  const { redSide } = await player.officialMatch(matchId);
  // The guest plays blue (ADR 021).
  const left = redSide === 'RIGHT';
  const canvas = page.locator('canvas');
  await canvas.scrollIntoViewIfNeeded();
  const box = await canvas.boundingBox();
  if (!box) {
    throw new Error('A mesa não está na tela.');
  }
  const mmPerPixel = VIEW.widthMm / box.width;
  const at = (depthMm: number, lateralMm: number) => ({
    x: box.x + ((left ? depthMm : VIEW.tableWidthMm - depthMm) + VIEW.offsetMm) / mmPerPixel,
    y: box.y + (lateralMm + VIEW.offsetMm) / mmPerPixel,
  });

  const place = at(180, 250);
  await page.touchscreen.tap(place.x, place.y);
  await expectNear(player.exact('Distância da borda'), 180, mmPerPixel);
  await expectNear(player.exact('Posição lateral'), 250, mmPerPixel);

  await dragWithFinger(page, place, at(580, 250));
  // 0.15% for each mm of the 400 mm drag.
  await expectNear(player.exact('Força'), 60, 0.3 * mmPerPixel);
  await expectNear(player.exact('Ângulo'), 0, 3);
  const values = await Promise.all(
    ['Posição lateral', 'Ângulo', 'Força'].map((label) => player.exact(label).inputValue()),
  );
  expect((await player.officialMatch(matchId)).phase).toBe('AIMING');

  const { command, status } = await player.launch(() => player.launchButton.tap());
  expect(status).toBe(202);
  expect([command.position.yMm, command.angleDeg, command.powerPct]).toEqual(values.map(Number));
}

async function tabTo(page: Page, control: Locator): Promise<void> {
  const focused = () => control.evaluate((element) => element === document.activeElement);
  for (let presses = 0; presses < 30 && !(await focused()); presses++) {
    await page.keyboard.press('Tab');
  }
  await expect(control).toBeFocused();
}

async function dragWithFinger(
  page: Page,
  from: { x: number; y: number },
  to: { x: number; y: number },
): Promise<void> {
  // Playwright only taps; the browser protocol sends the same touch input a finger would.
  const browser = await page.context().newCDPSession(page);
  const touch = (
    type: 'touchStart' | 'touchMove' | 'touchEnd',
    points: { x: number; y: number }[],
  ) => browser.send('Input.dispatchTouchEvent', { type, touchPoints: points });
  await touch('touchStart', [from]);
  for (const part of [0.25, 0.5, 0.75, 1]) {
    await touch('touchMove', [
      { x: from.x + (to.x - from.x) * part, y: from.y + (to.y - from.y) * part },
    ]);
  }
  // A finger that leaves while still moving starts a fling, and Chromium uses the next tap only to stop it.
  await page.waitForTimeout(FINGER_REST_MS);
  await touch('touchEnd', []);
  await browser.detach();
}

async function expectNear(field: Locator, expected: number, tolerance: number): Promise<void> {
  await expect
    .poll(async () => Math.abs(Number(await field.inputValue()) - expected))
    .toBeLessThanOrEqual(tolerance);
}

async function expectNoSidewaysScroll(page: Page): Promise<void> {
  const overflow = await page.evaluate(
    () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
  );
  expect(overflow).toBeLessThanOrEqual(0);
}
