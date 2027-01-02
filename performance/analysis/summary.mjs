import { durationMs, summarize } from './stats.mjs';

const PACE = 'br.com.discstrike.SimulationPace';

/**
 * Numbers of each window, from one or more executions of the same plan. The samples of the executions are joined
 * before the percentiles; a percentile of percentiles would mean nothing.
 *
 * @param runs each with its samples, events of the recording and processor readings
 */
export function summarizeWindows(runs) {
  const names = runs[0].samples.filter(isMeasured).map(({ name }) => name);
  return names.map((name) => summarizeWindow(runs.map((run) => cut(run, name))));
}

function isMeasured({ kind, name }) {
  return kind === 'window' && name !== 'warm-up';
}

function cut({ samples, events, cpu }, name) {
  const window = samples.find((sample) => sample.kind === 'window' && sample.name === name);
  const inside = (at) => at >= window.start && at < window.end;
  return {
    window,
    samples: samples.filter(({ kind, at }) => kind !== 'window' && inside(at)),
    events: events && events.filter(({ values }) => inside(Date.parse(values.startTime))),
    cpu: cpu[name],
  };
}

function summarizeWindow(cuts) {
  const samples = cuts.flatMap((part) => part.samples);
  const frames = samples.filter(({ kind }) => kind === 'frame');
  const following = frames.filter(({ intervalMs }) => intervalMs !== undefined);
  const seconds = cuts.reduce((total, { window }) => total + (window.end - window.start) / 1000, 0);
  return {
    duels: cuts[0].window.duels,
    runs: cuts.length,
    seconds,
    http: summarizeRoutes(samples.filter(({ kind }) => kind === 'http')),
    httpPerSecond: samples.filter(({ kind }) => kind === 'http').length / seconds,
    frames: {
      deliveryDelayMs: summarize(frames.map(({ delayMs }) => delayMs)),
      intervalErrorMs: summarize(following.map(({ intervalMs, plannedMs }) => Math.abs(intervalMs - plannedMs))),
      missing: frames.reduce((total, { missing }) => total + missing, 0),
    },
    ...(cuts.every(({ events }) => events) && summarizeRecording(cuts.flatMap(({ events }) => events), seconds)),
    cpu: cuts.map(({ cpu }) => cpu),
    generatorLoopDelayP99Ms: Math.max(...cuts.map(({ window }) => window.loopDelayP99Ms)),
  };
}

function summarizeRoutes(calls) {
  const routes = Map.groupBy(calls, ({ route }) => route);
  return Object.fromEntries(
    [...routes].sort(([a], [b]) => a.localeCompare(b)).map(([route, group]) => [route, summarize(group.map(({ ms }) => ms))]),
  );
}

function summarizeRecording(events, seconds) {
  const of = (type) => events.filter((event) => event.type === type).map(({ values }) => values);
  const paces = of(PACE);
  const collections = of('jdk.GarbageCollection');
  const heapAfter = of('jdk.GCHeapSummary').filter(({ when }) => when === 'After GC').map(({ heapUsed }) => heapUsed / 2 ** 20);
  return {
    ticks: {
      delayMs: summarize(paces.map(({ delay }) => durationMs(delay))),
      skippedFrames: paces.filter(({ skipped }) => skipped).length,
    },
    gc: {
      count: collections.length,
      pauseMs: summarize(collections.map(({ sumOfPauses }) => durationMs(sumOfPauses))),
      pausePercent: (collections.reduce((total, { sumOfPauses }) => total + durationMs(sumOfPauses), 0) / (seconds * 1000)) * 100,
      heapAfterMaxMb: heapAfter.length ? Math.max(...heapAfter) : null,
    },
  };
}

const number = (value, digits = 1) =>
  value === null || value === undefined ? '—' : value.toFixed(digits).replace('.', ',');
const row = (cells) => `| ${cells.join(' | ')} |`;
const table = (titles, rows) => [row(titles), row(titles.map(() => '---')), ...rows.map(row)].join('\n');
const spread = ({ count, p50, p95, p99, max }, digits) => [
  String(count),
  ...[p50, p95, p99, max].map((value) => number(value, digits)),
];

function range(values, digits) {
  const [low, high] = [Math.min(...values), Math.max(...values)].map((value) => number(value, digits));
  return low === high ? low : `${low} a ${high}`;
}

/** Tables in Markdown, ready for the documentation. */
export function toMarkdown(windows) {
  const active = windows.filter(({ duels }) => duels > 0);
  const titles = ['n', 'p50', 'p95', 'p99', 'máx.'];
  const services = Object.keys(windows[0].cpu[0].cores);
  const sections = [
    ['CPU por contêiner (núcleos, menor e maior execução)', table(
      ['Duelos', ...services, 'Servidor contido (ms/s)', 'Memória do servidor (MB)', 'CPU do host (%)'],
      windows.map(({ duels, cpu }) => [
        duels,
        ...services.map((service) => range(cpu.map(({ cores }) => cores[service]), 3)),
        range(cpu.map(({ throttledMsPerSecond }) => throttledMsPerSecond), 1),
        range(cpu.map(({ serverMemoryMb }) => serverMemoryMb), 0),
        range(cpu.map(({ hostPercent }) => hostPercent), 0),
      ]),
    )],
    ['Entrega de frame: do servidor ao cliente (ms)', table(['Duelos', ...titles, 'Frames não recebidos'],
      active.map(({ duels, frames }) => [duels, ...spread(frames.deliveryDelayMs, 0), frames.missing]))],
    ['Desvio do intervalo entre frames no cliente (ms)', table(['Duelos', ...titles],
      active.map(({ duels, frames }) => [duels, ...spread(frames.intervalErrorMs, 1)]))],
    ['Latência HTTP (ms)', table(['Duelos', 'Rota', ...titles],
      active.flatMap(({ duels, http }) =>
        Object.entries(http).map(([route, latency]) => [duels, `\`${route}\``, ...spread(latency, 1)])))],
  ];
  if (active.every(({ ticks }) => ticks)) {
    sections.unshift(
      ['Atraso do tick no servidor (ms)', table(['Duelos', ...titles, 'Frames pulados'],
        active.map(({ duels, ticks }) => [duels, ...spread(ticks.delayMs, 3), ticks.skippedFrames]))],
      ['GC', table(['Duelos', 'Coletas', 'Pausa p50 (ms)', 'Pausa máx. (ms)', 'Tempo em pausa (%)', 'Heap após GC, máx. (MB)'],
        windows.map(({ duels, gc }) => [
          duels, gc.count, number(gc.pauseMs.p50, 2), number(gc.pauseMs.max, 2), number(gc.pausePercent, 3),
          number(gc.heapAfterMaxMb, 0),
        ]))],
    );
  }
  return sections.map(([title, body]) => `### ${title}\n\n${body}\n`).join('\n');
}
