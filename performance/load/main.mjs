import { monitorEventLoopDelay } from 'node:perf_hooks';
import { setTimeout as sleep } from 'node:timers/promises';
import { usernames } from '../plan.mjs';
import { Duel } from './duel.mjs';
import { Player } from './player.mjs';
import { Samples } from './samples.mjs';

/**
 * Plays ordinary matches in the disposable environment. Any refusal, timeout or lost connection ends the execution:
 * a baseline with failures would measure something else. The lines starting with "@" tell run.mjs the windows.
 */
/** The duels go on while run.mjs reads the processor, or the reading would include all of them ending at once. */
const READING_MS = 3_000;
const plan = JSON.parse(process.env.PERF_PLAN);
const samples = new Samples('/results/samples.ndjson');
const failure = Promise.withResolvers();
failure.promise.catch(() => {});

function tell(event, fields = {}) {
  console.log(`@${JSON.stringify({ event, ...fields })}`);
}

async function playDuring(players, duels, seconds, name) {
  const active = Array.from(
    { length: duels },
    (_, index) =>
      new Duel(
        players[index * 2],
        players[index * 2 + 1],
        { seed: plan.seed * 1000 + index, thinkMs: plan.thinkMs },
        samples,
        failure.reject,
      ),
  );
  for (const duel of active) {
    await duel.start();
  }
  await sleep(plan.settleSeconds * 1000);
  const loop = monitorEventLoopDelay({ resolution: 10 });
  loop.enable();
  const start = Date.now();
  tell('window-start', { name, duels });
  await sleep(seconds * 1000);
  tell('window-end', { name, duels });
  samples.add('window', { name, duels, start, end: Date.now(), loopDelayP99Ms: loop.percentile(99) / 1e6 });
  loop.disable();
  await sleep(READING_MS);
  await Promise.all(active.map((duel) => duel.stop()));
}

async function run() {
  const players = usernames(plan.duels).map((username) => new Player(username, samples));
  for (const player of players) {
    await player.signIn(process.env.PERF_PLAYER_PASSWORD);
  }
  await playDuring(players, plan.warmUp.duels, plan.warmUp.seconds, 'warm-up');
  for (const { duels, seconds } of plan.windows) {
    await playDuring(players, duels, seconds, `duels-${duels}`);
  }
}

try {
  await Promise.race([run(), failure.promise]);
  await samples.close();
  process.exit(0);
} catch (error) {
  console.error(`FALHA: ${error.stack}`);
  await samples.close();
  process.exit(1);
}
