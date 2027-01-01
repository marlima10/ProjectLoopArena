import { expect, test } from '@playwright/test';
import { runCleanup, withoutSecrets } from './support/cleanup';

test('uma etapa da limpeza que falha não impede as seguintes', async () => {
  const done: string[] = [];
  const step = (name: string, failure?: string) => ({
    name,
    run: () => {
      done.push(name);
      return failure ? Promise.reject(new Error(failure)) : Promise.resolve();
    },
  });

  const cleanup = runCleanup([
    step('logs', 'sem resposta em /login?code=abc123'),
    step('contêineres'),
    step('imagem', 'em uso'),
    step('diretório'),
  ]);

  await expect(cleanup).rejects.toThrow(/logs: .*code=\[removido\]\nimagem: .*em uso$/);
  expect(done).toEqual(['logs', 'contêineres', 'imagem', 'diretório']);
});

test('a evidência não leva códigos de login nem estado autenticado', () => {
  const log = [
    'GET /login/oauth2/code/keycloak?state=s3gredo&session_state=s3gredo&code=s3gredo HTTP/1.1',
    'Cookie: SESSION=s3gredo; outro=1',
    '{"token":"s3gredo","inviteCode":"s3gredo"}',
    'password=s3gredo',
  ].join('\n');

  const clean = withoutSecrets(log);

  expect(clean).not.toContain('s3gredo');
  expect(clean).toContain('GET /login/oauth2/code/keycloak?');
});
