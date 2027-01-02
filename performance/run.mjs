// Mede o Loop Arena em um ambiente descartável e próprio. Guia: docs/DESEMPENHO.md
import { execFile, spawn } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { chmod, mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { cpus, tmpdir, totalmem } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { createInterface } from 'node:readline';
import { fileURLToPath } from 'node:url';
import { parseArgs, promisify } from 'node:util';
import { evaluateGate } from './analysis/gate.mjs';
import { summarizeWindows, toMarkdown } from './analysis/summary.mjs';
import { planFor, progressionPlans, usernames } from './plan.mjs';

const run = promisify(execFile);
const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const JDK_IMAGE = 'eclipse-temurin:25.0.5.1_2-jdk-noble';
const RECORDING = [
  '-XX:StartFlightRecording=settings=default,dumponexit=true,filename=/recordings/server.jfr',
  '-XX:FlightRecorderOptions=repository=/tmp/jfr',
].join(' ');
const RECORDED_EVENTS = 'br.com.discstrike.SimulationPace,jdk.GarbageCollection,jdk.GCHeapSummary,jdk.GCConfiguration';
const SERVICES = ['server', 'postgres', 'web', 'keycloak'];
/** One reading of the control group of a container, which Docker Desktop may still keep in version 1. */
const READ_USAGE = `
read uptime rest < /proc/uptime; echo "uptime $uptime"
cd /sys/fs/cgroup
if [ -f cpu.stat ]; then cat cpu.stat memory.stat
else echo "usage_nsec $(cat cpuacct/cpuacct.usage)"; cat cpu/cpu.stat memory/memory.stat
fi`;

const { values: options } = parseArgs({
  options: {
    profile: { type: 'string', default: 'baseline' },
    runs: { type: 'string', default: '3' },
    /** Measures the cost of the recording itself: the ticks and the GC are not measured. */
    'without-recording': { type: 'boolean', default: false },
  },
});
const progression = options.profile === 'progression';
const runs = Number(options.runs);
if (!Number.isInteger(runs) || runs < 1 || runs > 5) {
  throw new Error('Use de 1 a 5 execuções.');
}
if (progression && options['without-recording']) {
  throw new Error('A progressão precisa da gravação para decidir se avança.');
}
// The progression plays each level once.
const plans = progression ? progressionPlans() : Array(runs).fill(planFor(options.profile));

const id = `perf-${process.pid}`;
const resultsDir = join(ROOT, 'performance/results', new Date().toISOString().replaceAll(':', '-').slice(0, 19));
const realmDir = await mkdtemp(join(tmpdir(), 'loop-arena-perf-'));
const secret = () => randomBytes(16).toString('hex');
// Exported values win over the .env file, so the developer's passwords are never used.
const env = {
  ...process.env,
  IMAGE_TAG: id,
  PERF_REALM_DIR: realmDir,
  PERF_PLAN: JSON.stringify(plans[0]),
  PERF_JAVA_OPTIONS: options['without-recording'] ? '' : RECORDING,
  PERF_RUN_DIR: resultsDir,
  DB_PASSWORD: secret(),
  KEYCLOAK_ADMIN_PASSWORD: secret(),
  OIDC_CLIENT_SECRET: secret(),
  DEV_PLAYER_PASSWORD: secret(),
};
const composeArgs = [
  'compose', '--project-name', `discstrike-${id}`, '--project-directory', ROOT,
  '--file', join(ROOT, 'docker-compose.yml'), '--file', join(ROOT, 'performance/compose.yml'),
];
const docker = async (...args) =>
  (await run('docker', args, { cwd: ROOT, env, maxBuffer: 1024 * 1024 * 1024 })).stdout;
const compose = (...args) => docker(...composeArgs, ...args);

/** The development realm with this address and the synthetic players. It only has password placeholders. */
async function writeRealm(plan) {
  const file = 'discstrike-realm.json';
  const realm = JSON.parse(await readFile(join(ROOT, 'infrastructure/docker/keycloak', file), 'utf8'));
  for (const client of realm.clients) {
    client.redirectUris = ['http://web:8080/login/oauth2/code/keycloak'];
    client.attributes['post.logout.redirect.uris'] = 'http://web:8080/*';
  }
  const [model] = realm.users;
  realm.users = usernames(plan.duels).map((username) => ({ ...model, username, email: `${username}@example.com` }));
  await writeFile(join(realmDir, file), JSON.stringify(realm));
  // The Keycloak container runs as another user.
  await chmod(realmDir, 0o755);
}

async function readUsage(service) {
  const text = await compose('exec', '-T', service, 'sh', '-c', READ_USAGE);
  const stat = Object.fromEntries(text.trim().split('\n').map((line) => line.split(' ')));
  const version2 = 'usage_usec' in stat;
  return {
    seconds: Number(stat.uptime),
    cpuSeconds: version2 ? stat.usage_usec / 1e6 : stat.usage_nsec / 1e9,
    throttledMs: version2 ? stat.throttled_usec / 1e3 : stat.throttled_time / 1e6,
    // Without the cache of files, which the system takes back when it needs.
    memoryMb: (version2 ? stat.anon : stat.total_rss) / 2 ** 20,
  };
}

/** Everything the computer is doing, to reveal work that has nothing to do with the measurement. */
function readHost() {
  const times = cpus().map((cpu) => cpu.times);
  const idle = times.reduce((total, time) => total + time.idle, 0);
  return { idle, total: times.reduce((total, time) => total + Object.values(time).reduce((a, b) => a + b), 0) };
}

async function readAll() {
  const host = readHost();
  const usages = await Promise.all(SERVICES.map(readUsage));
  return { host, services: Object.fromEntries(SERVICES.map((service, index) => [service, usages[index]])) };
}

function usageBetween(start, end) {
  const rate = (service, field) =>
    (end.services[service][field] - start.services[service][field]) /
    (end.services[service].seconds - start.services[service].seconds);
  return {
    cores: Object.fromEntries(SERVICES.map((service) => [service, rate(service, 'cpuSeconds')])),
    throttledMsPerSecond: rate('server', 'throttledMs'),
    serverMemoryMb: end.services.server.memoryMb,
    hostPercent: 100 * (1 - (end.host.idle - start.host.idle) / (end.host.total - start.host.total)),
  };
}

/** Runs the load and reads the processor at the borders of each window. */
async function playLoad(runDir) {
  const load = spawn('docker', [...composeArgs, 'run', '--rm', '-T', '--no-deps', 'load'], {
    cwd: ROOT, env, stdio: ['ignore', 'pipe', 'inherit'],
  });
  const finished = new Promise((done, failed) => {
    load.once('error', failed);
    load.once('close', done);
  });
  const readings = {};
  for await (const line of createInterface({ input: load.stdout })) {
    if (!line.startsWith('@')) {
      console.log(line);
      continue;
    }
    const { event, name } = JSON.parse(line.slice(1));
    (readings[name] ??= {})[event] = await readAll();
    // Kept even if the load fails later.
    await writeFile(join(runDir, 'readings.json'), JSON.stringify(readings, null, 2));
    if (event === 'window-start') {
      console.log(`  janela ${name}`);
    }
  }
  if ((await finished) !== 0) {
    throw new Error('O gerador de carga falhou; a execução não vale como medida.');
  }
  const cpu = {};
  for (const [name, reading] of Object.entries(readings)) {
    cpu[name] = usageBetween(reading['window-start'], reading['window-end']);
  }
  return cpu;
}

async function readRecording(runDir) {
  const text = await docker('run', '--rm', '--network', 'none', '--env', 'TZ=UTC', '--volume', `${runDir}:/recordings:ro`,
    JDK_IMAGE, 'jfr', 'print', '--json', '--events', RECORDED_EVENTS, '/recordings/server.jfr');
  return JSON.parse(text).recording.events;
}

async function measureOnce(plan, index) {
  const runDir = join(resultsDir, `run-${index}`);
  await mkdir(runDir, { recursive: true });
  // The containers write here as other users.
  await chmod(runDir, 0o777);
  env.PERF_RUN_DIR = runDir;
  env.PERF_PLAN = JSON.stringify(plan);
  await writeRealm(plan);
  try {
    await compose('up', '--detach', '--no-build', '--wait', '--wait-timeout', '180');
    const cpu = await playLoad(runDir);
    // A normal stop makes the JVM write the recording.
    await compose('stop', '--timeout', '30', 'server');
    await writeFile(join(runDir, 'cpu.json'), JSON.stringify(cpu, null, 2));
    const samples = (await readFile(join(runDir, 'samples.ndjson'), 'utf8')).trim().split('\n').map((line) => JSON.parse(line));
    return { samples, cpu, events: options['without-recording'] ? null : await readRecording(runDir) };
  } catch (error) {
    // Keeps the recording and the log of what was measured until the failure.
    await compose('stop', '--timeout', '30', 'server').catch(() => {});
    await writeFile(join(runDir, 'server.log'), await compose('logs', '--no-color', 'server').catch(String));
    throw error;
  } finally {
    await compose('--profile', 'load', 'down', '--volumes', '--remove-orphans', '--timeout', '5');
  }
}

async function otherContainers() {
  return (await docker('ps', '--format', '{{.Names}}')).trim().split('\n').filter(Boolean);
}

async function describeEnvironment(measured, containersAtStart) {
  const collectors = measured[0].events?.find(({ type }) => type === 'jdk.GCConfiguration')?.values;
  return {
    startedAt: new Date().toISOString(),
    profile: options.profile,
    plans: progression ? plans : plans.slice(0, 1),
    commit: (await run('git', ['rev-parse', 'HEAD'], { cwd: ROOT })).stdout.trim(),
    uncommittedChanges: (await run('git', ['status', '--porcelain'], { cwd: ROOT })).stdout !== '',
    host: { processor: cpus()[0].model.trim(), logicalProcessors: cpus().length, memoryGb: totalmem() / 2 ** 30 },
    docker: (await docker('info', '--format', '{{.OperatingSystem}}, Docker {{.ServerVersion}}, {{.KernelVersion}}, {{.NCPU}} CPUs, {{.MemTotal}} bytes')).trim(),
    otherContainers: { atStart: containersAtStart, atEnd: await otherContainers() },
    gc: collectors && { young: collectors.youngCollector, old: collectors.oldCollector },
  };
}

async function writeSummary(windows, measured, containersAtStart) {
  const environment = await describeEnvironment(measured, containersAtStart);
  await writeFile(join(resultsDir, 'summary.json'), JSON.stringify({ environment, windows }, null, 2));
  await writeFile(join(resultsDir, 'summary.md'), toMarkdown(windows));
}

/** Goes up one level at a time. The first level that fails or has no room to spare is the last one. */
async function climb(containersAtStart) {
  const measured = [];
  const windows = [];
  const gates = [];
  for (const [index, plan] of plans.entries()) {
    console.log(`Nível de ${plan.duels} duelos`);
    measured.push(await measureOnce(plan, index + 1));
    windows.push(...summarizeWindows(measured.slice(-1)));
    const gate = evaluateGate(windows.at(-1));
    gates.push(gate);
    await writeFile(join(resultsDir, 'gates.json'), JSON.stringify(gates, null, 2));
    // Written at each level, so that a failure in the next one loses nothing.
    await writeSummary(windows, measured, containersAtStart);
    console.table(gate.checks);
    if (!gate.passed) {
      console.log(`A progressão parou em ${plan.duels} duelos: um critério não foi atendido.`);
      process.exitCode = 2;
      break;
    }
  }
  return windows;
}

async function repeat(containersAtStart) {
  const measured = [];
  for (const [index, plan] of plans.entries()) {
    console.log(`Execução ${index + 1} de ${plans.length}`);
    measured.push(await measureOnce(plan, index + 1));
  }
  const windows = summarizeWindows(measured);
  await writeSummary(windows, measured, containersAtStart);
  return windows;
}

async function removeEverything() {
  await compose('--profile', 'load', 'down', '--volumes', '--remove-orphans', '--timeout', '5').catch(console.error);
  for (const service of ['web', 'server']) {
    await docker('image', 'rm', `discstrike-${service}:${id}`).catch(() => {});
  }
  await rm(realmDir, { recursive: true, force: true });
}

for (const signal of ['SIGINT', 'SIGTERM']) {
  process.once(signal, () => void removeEverything().finally(() => process.exit(130)));
}

try {
  await mkdir(resultsDir, { recursive: true });
  console.log('Criando as imagens...');
  await compose('build', '--quiet');
  const containersAtStart = await otherContainers();
  if (containersAtStart.length > 0) {
    console.warn(`Atenção: ${containersAtStart.length} contêineres de outros trabalhos podem afetar os números.`);
  }
  const windows = await (progression ? climb : repeat)(containersAtStart);
  console.log(`\n${toMarkdown(windows)}\nResultados em ${resultsDir}`);
} finally {
  await removeEverything();
}
