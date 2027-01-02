import assert from 'node:assert/strict';
import { test } from 'node:test';
import { durationMs, summarize } from './analysis/stats.mjs';
import { evaluateGate } from './analysis/gate.mjs';
import { summarizeWindows, toMarkdown } from './analysis/summary.mjs';
import { chooseLaunch, seededRandom } from './load/launch.mjs';
import { decodeFrame, encodeFrame } from './load/stomp.mjs';
import { planFor, progressionPlans, usernames } from './plan.mjs';

test('percentis são valores medidos e somem quando há poucas amostras', () => {
  const values = Array.from({ length: 100 }, (_, index) => 100 - index);

  assert.deepEqual(summarize(values), { count: 100, p50: 50, p95: 95, p99: null, max: 100 });
  assert.deepEqual(summarize([7]), { count: 1, p50: null, p95: null, p99: null, max: 7 });
  assert.deepEqual(summarize([]), { count: 0, p50: null, p95: null, p99: null, max: null });
});

test('durações do jfr viram milissegundos', () => {
  assert.equal(durationMs('PT0.0005S'), 0.5);
  assert.equal(durationMs('PT1M2S'), 62_000);
  assert.equal(durationMs('PT0S'), 0);
  assert.throws(() => durationMs('3 ms'), /inválida/);
});

test('o frame STOMP ignora heartbeat e desfaz os escapes', () => {
  assert.equal(decodeFrame('\n'), null);
  assert.deepEqual(decodeFrame('MESSAGE\ndestination:/topic/a\\cb\na:1\na:2\n\n{"x":"1\\n\\n2"}\0'), {
    command: 'MESSAGE',
    headers: { destination: '/topic/a:b', a: '1' },
    body: '{"x":"1\\n\\n2"}',
  });
  assert.equal(encodeFrame('SUBSCRIBE', { id: '1', destination: '/topic/a' }), 'SUBSCRIBE\nid:1\ndestination:/topic/a\n\n\0');
});

test('a mesma semente repete os lançamentos, sempre em lugar livre e do lado certo', () => {
  const discs = [{ xMm: 2415, yMm: 600 }, { xMm: 2400, yMm: 900 }];
  const launches = (seed) => {
    const random = seededRandom(seed);
    return Array.from({ length: 200 }, () => chooseLaunch(random, 'RIGHT', discs));
  };

  assert.deepEqual(launches(1), launches(1));
  assert.notDeepEqual(launches(1), launches(2));
  for (const { position, angleDeg, powerPct } of launches(1)) {
    assert.equal(position.xMm, 2415);
    assert.ok(discs.every((disc) => Math.hypot(disc.xMm - position.xMm, disc.yMm - position.yMm) >= 80));
    assert.ok(Math.abs(angleDeg) <= 8 && powerPct >= 55 && powerPct <= 85);
  }
  assert.equal(chooseLaunch(seededRandom(1), 'LEFT', []).position.xMm, 125);
});

test('os perfis são limitados e cada duelo tem dois jogadores próprios', () => {
  const plan = planFor('baseline');
  assert.ok(plan.duels <= 10);
  assert.equal(new Set(usernames(plan.duels)).size, plan.duels * 2);
  assert.throws(() => planFor('stress'), /Perfil desconhecido/);
});

test('a progressão sobe de 10 para 50 e 100 com o aquecimento e a janela do baseline', () => {
  const baseline = planFor('baseline');
  const plans = progressionPlans();

  assert.deepEqual(plans.map(({ duels }) => duels), [10, 50, 100]);
  for (const plan of plans) {
    assert.deepEqual(plan.warmUp, baseline.warmUp);
    assert.deepEqual(plan.thinkMs, baseline.thinkMs);
    assert.deepEqual(plan.windows, [{ duels: plan.duels, seconds: baseline.windows.at(-1).seconds }]);
  }
});

test('um nível só passa com folga em todos os critérios medidos', () => {
  const comfortable = {
    duels: 10,
    ticks: { skippedFrames: 0, delayMs: { p95: 0.4 } },
    frames: { missing: 0, deliveryDelayMs: { p95: 2 } },
    http: { 'POST /matches/{id}/shots': { p95: 33 } },
    cpu: [{ cores: { server: 0.2 }, throttledMsPerSecond: 0, serverMemoryMb: 460 }],
    generatorLoopDelayP99Ms: 11,
  };
  const failures = (change) =>
    evaluateGate({ ...comfortable, ...change }).checks.filter(({ passed }) => !passed).map(({ name }) => name);

  assert.equal(evaluateGate(comfortable).passed, true);
  assert.deepEqual(failures({ ticks: { skippedFrames: 1, delayMs: { p95: 51 } } }), ['Frames pulados', 'Atraso do tick, p95 (ms)']);
  assert.deepEqual(failures({ http: {} }), ['Lançamento, p95 (ms)']);
  assert.deepEqual(
    failures({ cpu: [comfortable.cpu[0], { cores: { server: 1.1 }, throttledMsPerSecond: 11, serverMemoryMb: 1600 }] }),
    ['CPU do servidor (núcleos)', 'Servidor contido (ms/s)', 'Memória do servidor (MB)'],
  );
});

const START = Date.parse('2027-01-01T12:00:00Z');

function measuredRun(delayMs) {
  const at = START + 500;
  const event = (type, values) => ({ type, values: { startTime: '2027-01-01T12:00:00.5Z', ...values } });
  return {
    samples: [
      { kind: 'http', at: START - 1, route: 'GET /matches/{id}', status: 200, ms: 999 },
      { kind: 'http', at, route: 'GET /matches/{id}', status: 200, ms: 4 },
      { kind: 'frame', at, delayMs, missing: 1 },
      { kind: 'frame', at, delayMs, intervalMs: 47, plannedMs: 50, missing: 2 },
      { kind: 'window', name: 'warm-up', duels: 2, start: START - 1000, end: START, loopDelayP99Ms: 1 },
      { kind: 'window', name: 'duels-2', duels: 2, start: START, end: START + 1000, loopDelayP99Ms: delayMs },
    ],
    events: [
      event('br.com.discstrike.SimulationPace', { delay: 'PT0.0002S', skipped: false }),
      event('br.com.discstrike.SimulationPace', { delay: 'PT0.06S', skipped: true }),
      event('jdk.GarbageCollection', { sumOfPauses: 'PT0.01S' }),
      event('jdk.GCHeapSummary', { when: 'Before GC', heapUsed: 90 * 2 ** 20 }),
      event('jdk.GCHeapSummary', { when: 'After GC', heapUsed: 30 * 2 ** 20 }),
      { type: 'jdk.GarbageCollection', values: { startTime: '2027-01-01T12:00:01Z', sumOfPauses: 'PT9S' } },
    ],
    cpu: {
      'duels-2': { cores: { server: 0.25 }, throttledMsPerSecond: 0, serverMemoryMb: 400, hostPercent: 5 },
    },
  };
}

test('cada janela junta as execuções e separa atraso do tick, entrega e intervalo', () => {
  const [window, ...others] = summarizeWindows([measuredRun(2), measuredRun(6)]);

  assert.deepEqual(others, []);
  assert.equal(window.runs, 2);
  assert.equal(window.seconds, 2);
  assert.equal(window.httpPerSecond, 1);
  assert.deepEqual(window.http['GET /matches/{id}'], { count: 2, p50: null, p95: null, p99: null, max: 4 });
  assert.equal(window.ticks.delayMs.max, 60);
  assert.equal(window.ticks.skippedFrames, 2);
  assert.equal(window.frames.deliveryDelayMs.max, 6);
  assert.equal(window.frames.intervalErrorMs.max, 3);
  assert.equal(window.frames.missing, 6);
  assert.equal(window.gc.count, 2);
  assert.equal(window.gc.pausePercent, 1);
  assert.equal(window.gc.heapAfterMaxMb, 30);
  assert.equal(window.generatorLoopDelayP99Ms, 6);
  assert.match(toMarkdown([window]), /Atraso do tick no servidor/);
});

test('sem gravação não há números de tick nem de GC', () => {
  const [window] = summarizeWindows([{ ...measuredRun(2), events: null }]);

  assert.equal(window.ticks, undefined);
  assert.doesNotMatch(toMarkdown([window]), /Atraso do tick|### GC/);
});
