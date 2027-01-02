import assert from 'node:assert/strict';
import { createAccount } from './admin.mjs';
import { Browser, pageId } from './browser.mjs';
import { check } from './check.mjs';
import { GAMER, GAMER_UNVERIFIED } from './players.mjs';

const ME = '/api/v1/auth/me';

check('o jogo abre e encerra a sessão de uma conta com e-mail confirmado', async () => {
  await createAccount(GAMER, { emailVerified: true });
  const browser = new Browser();
  await browser.signInToGame(GAMER.username, GAMER.password);

  const me = await browser.callGame(ME);
  assert.ok(me.status === 200, 'o jogo não abriu a sessão');
  assert.ok((await me.json()).displayName === GAMER.username, 'o jogo abriu a sessão de outro jogador');

  const { token } = await (await browser.callGame('/api/v1/auth/csrf')).json();
  const logout = await browser.callGame('/api/v1/auth/logout', { method: 'POST', headers: { 'X-CSRF-TOKEN': token } });
  assert.ok(logout.status === 204, 'o logout foi recusado');
  assert.ok((await browser.callGame(ME)).status === 401, 'a sessão do jogo continuou aberta');
  assert.ok(pageId(await browser.openGameLogin()) === 'login-login', 'a sessão do Keycloak continuou aberta');
});

check('o jogo não abre sessão para uma conta com e-mail não confirmado', async () => {
  await createAccount(GAMER_UNVERIFIED, { emailVerified: false });
  const browser = new Browser();
  await browser.signInToGame(GAMER_UNVERIFIED.username, GAMER_UNVERIFIED.password);
  assert.ok((await browser.callGame(ME)).status === 401, 'o jogo abriu a sessão');
});
