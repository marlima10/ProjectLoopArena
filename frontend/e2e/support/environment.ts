import { execFile } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { chmod, mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { createServer } from 'node:net';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { promisify } from 'node:util';
import { runCleanup, withoutSecrets } from './cleanup';
import { allUsernames } from './identities';

const run = promisify(execFile);
const ROOT = resolve(__dirname, '../../..');
const RESULTS = resolve(__dirname, '../results');
const REALM_FILE = 'discstrike-realm.json';

interface Realm {
  clients: { redirectUris: string[]; attributes: Record<string, string> }[];
  users: { username: string; email: string; firstName: string; lastName: string }[];
}

/** Starts the whole application in a disposable Compose project. Returns what removes it. */
export default async function startEnvironment(): Promise<() => Promise<void>> {
  const id = `e2e-${String(process.pid)}`;
  const realmDir = await mkdtemp(join(tmpdir(), 'loop-arena-e2e-'));
  const webPort = await freePort();
  const baseUrl = `http://localhost:${String(webPort)}`;
  const playerPassword = randomSecret();
  // Exported values win over the .env file, so the developer's passwords and ports are never used.
  const env = {
    ...process.env,
    IMAGE_TAG: id,
    WEB_PORT: String(webPort),
    KEYCLOAK_PORT: String(await freePort()),
    E2E_REALM_DIR: realmDir,
    DB_PASSWORD: randomSecret(),
    KEYCLOAK_ADMIN_PASSWORD: randomSecret(),
    OIDC_CLIENT_SECRET: randomSecret(),
    DEV_PLAYER_PASSWORD: playerPassword,
  };
  const docker = (...args: string[]) =>
    run('docker', args, { cwd: ROOT, env, maxBuffer: 64 * 1024 * 1024 });
  const files = ['docker-compose.yml', 'infrastructure/docker/e2e.compose.yml'];
  const compose = (...args: string[]) =>
    docker(
      'compose',
      '--project-name',
      `discstrike-${id}`,
      ...files.flatMap((file) => ['--file', file]),
      ...args,
    );

  const remove = () =>
    runCleanup([
      { name: 'registros dos serviços', run: saveLogs },
      {
        name: 'contêineres, redes e volumes',
        run: () => compose('down', '--volumes', '--remove-orphans', '--timeout', '5'),
      },
      // One by one: when the build fails, only one of them may exist.
      ...['web', 'server'].map((service) => ({
        name: `imagem ${service}`,
        run: () => removeImage(`discstrike-${service}:${id}`),
      })),
      { name: 'diretório temporário', run: () => rm(realmDir, { recursive: true, force: true }) },
    ]);
  const saveLogs = async () => {
    // The web log is left out: its addresses carry the login codes.
    const { stdout } = await compose('logs', '--no-color', 'server', 'keycloak', 'postgres');
    await mkdir(RESULTS, { recursive: true });
    await writeFile(join(RESULTS, 'services.log'), withoutSecrets(stdout));
  };
  const removeImage = async (image: string) => {
    const { stdout } = await docker('image', 'ls', '--quiet', image);
    if (stdout.trim()) {
      await docker('image', 'rm', image);
    }
  };

  try {
    await writeRealm(realmDir, baseUrl);
    console.log('Criando as imagens...');
    await compose('build', '--quiet');
    console.log('Iniciando os serviços...');
    await compose('up', '--detach', '--no-build', '--wait', '--wait-timeout', '180');
  } catch (error) {
    // Playwright does not run the teardown of a setup that failed.
    await remove().catch((failure: unknown) => console.error(failure));
    throw error;
  }
  process.env['E2E_BASE_URL'] = baseUrl;
  process.env['E2E_PLAYER_PASSWORD'] = playerPassword;
  return remove;
}

/** The development realm, accepting this address and with the test players. It only has password placeholders. */
async function writeRealm(directory: string, baseUrl: string): Promise<void> {
  const source = join(ROOT, 'infrastructure/docker/keycloak', REALM_FILE);
  const realm = JSON.parse(await readFile(source, 'utf8')) as Realm;
  for (const client of realm.clients) {
    client.redirectUris = [`${baseUrl}/login/oauth2/code/keycloak`];
    client.attributes['post.logout.redirect.uris'] = `${baseUrl}/*`;
  }
  const [model] = realm.users;
  realm.users = allUsernames().map((username) => ({
    ...model,
    username,
    email: `${username}@example.com`,
  }));
  await writeFile(join(directory, REALM_FILE), JSON.stringify(realm));
  // The Keycloak container runs as another user.
  await chmod(directory, 0o755);
}

function randomSecret(): string {
  return randomBytes(16).toString('hex');
}

function freePort(): Promise<number> {
  return new Promise((found, failed) => {
    const server = createServer();
    server.once('error', failed);
    server.listen(0, '127.0.0.1', () => {
      const address = server.address();
      server.close(() => {
        if (address && typeof address === 'object') {
          found(address.port);
        } else {
          failed(new Error('Nenhuma porta livre.'));
        }
      });
    });
  });
}
