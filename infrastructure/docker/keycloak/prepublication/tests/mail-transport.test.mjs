// Runs after the other tests, because it changes the mail server of the realm.
import assert from 'node:assert/strict';
import { createAccount, failedRecoveryMails, useMailServer } from './admin.mjs';
import { Browser, assertSamePage } from './browser.mjs';
import { check } from './check.mjs';
import { RECOVERY, linkSentTo, messagesTo } from './mailbox.mjs';
import { IMPLICIT_TLS, NO_TLS, UNKNOWN } from './players.mjs';

check('o envio também funciona com TLS direto', async () => {
  await createAccount(IMPLICIT_TLS, { emailVerified: true });
  await useMailServer('mailpit-tls', { implicitTls: true });
  await new Browser().requestRecovery(IMPLICIT_TLS.email);
  assert.ok(await linkSentTo(IMPLICIT_TLS.email, RECOVERY, 'mailpit-tls'), 'a mensagem não chegou');
});

check('sem TLS nada é enviado, e a falha não muda a página de recuperação', async () => {
  await createAccount(NO_TLS, { emailVerified: true });
  await useMailServer('mailpit-plain', { implicitTls: false });
  const existing = await new Browser().requestRecovery(NO_TLS.email);

  const received = await messagesTo(NO_TLS.email, 'mailpit-plain');
  assert.ok(received.length === 0, 'uma mensagem foi enviada sem TLS');
  assert.ok((await failedRecoveryMails()) === 1, 'o Keycloak não chegou a tentar o envio');

  const unknown = await new Browser().requestRecovery(UNKNOWN.email);
  assertSamePage([existing, NO_TLS.email], [unknown, UNKNOWN.email], 'a falha no envio revelou a conta');
});
