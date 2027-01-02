import { CheckError } from './check.mjs';

const KEYCLOAK = 'http://keycloak:8080';
const REALM = '/admin/realms/discstrike';
const HTTPS = { 'X-Forwarded-Proto': 'https' };

async function signIn() {
  const response = await fetch(`${KEYCLOAK}/realms/master/protocol/openid-connect/token`, {
    method: 'POST',
    headers: HTTPS,
    body: new URLSearchParams({
      grant_type: 'password',
      client_id: 'admin-cli',
      username: 'admin',
      password: process.env.KEYCLOAK_ADMIN_PASSWORD,
    }),
  });
  if (!response.ok) throw new CheckError(`O administrador de teste não entrou: ${response.status}`);
  return (await response.json()).access_token;
}

async function request(method, path, body) {
  const response = await fetch(`${KEYCLOAK}${path}`, {
    method,
    headers: { ...HTTPS, Authorization: `Bearer ${await signIn()}`, 'Content-Type': 'application/json' },
    body: body && JSON.stringify(body),
  });
  if (!response.ok) throw new CheckError(`O Keycloak recusou a preparação do teste: ${response.status}`);
  return response;
}

/** The public pages never create an account with a password and an unconfirmed e-mail. */
export async function createAccount({ username, email, password }, { emailVerified }) {
  await request('POST', `${REALM}/users`, {
    username,
    email,
    emailVerified,
    enabled: true,
    firstName: 'Pessoa',
    lastName: 'Sintética',
    credentials: [{ type: 'password', value: password, temporary: false }],
  });
}

/** Changes only the receiver, as the operator can; everything else stays as imported. */
export async function useMailServer(host, { implicitTls }) {
  const { smtpServer } = await (await request('GET', REALM)).json();
  await request('PUT', REALM, {
    eventsEnabled: true,
    smtpServer: { ...smtpServer, host, ssl: String(implicitTls), password: process.env.SMTP_PASSWORD },
  });
}

export async function failedRecoveryMails() {
  const events = await (await request('GET', `${REALM}/events?type=SEND_RESET_PASSWORD_ERROR`)).json();
  return events.filter(({ error }) => error === 'email_send_failed').length;
}
