// Runs the original physics of the 0.3 simulator and records reference shots for the Java engine.
// Usage: node generate-fixtures.mjs <simulator.html> <output.tsv>
import { readFileSync, writeFileSync } from 'node:fs';
import vm from 'node:vm';

const [simulatorPath, outputPath] = process.argv.slice(2);
const html = readFileSync(simulatorPath, 'utf8');
const script = html.slice(html.indexOf('<script>') + 8, html.lastIndexOf('</script>'));

const BOOT = 'newMatch();requestAnimationFrame(tick);';
if (!script.includes(BOOT)) throw new Error('Unexpected simulator: boot line not found');

// Input defaults come from the HTML itself, so the physics runs with the published parameters.
const inputDefault = id => {
  const tag = html.match(new RegExp(`<input[^>]*id="?${id}"?[^>]*>`))?.[0];
  return tag?.match(/\bvalue="?([-\d.]+)/)?.[1];
};
const elements = new Map();
const element = id => {
  if (!elements.has(id)) {
    elements.set(id, { value: inputDefault(id), width: 1120, height: 612, getContext: () => ({}), addEventListener() {} });
  }
  return elements.get(id);
};

const sandbox = { document: { getElementById: element }, performance: { now: () => 0 }, console };
vm.runInNewContext(
  script.replace(BOOT, 'globalThis.sim={advance,makeDisc,cleanWorld,getScores,clearAt,config,DT,R,W,H,Z,setSide:v=>{redLeft=v}};'),
  sandbox);
const sim = sandbox.sim;
const config = sim.config();
for (const [key, value] of Object.entries(config)) {
  if (!Number.isFinite(value)) throw new Error(`Physics parameter not found in the HTML: ${key}`);
}

// Mulberry32: fixed seed, reproducible fixtures.
let seed = 20261230;
const random = () => {
  seed = (seed + 0x6d2b79f5) | 0;
  let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
  t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
  return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
};
const between = (min, max) => min + random() * (max - min);
const round3 = v => Math.round(v * 1000) / 1000;

const lines = [];
const write = (...fields) => lines.push(fields.join('\t'));
const writeDisc = (kind, d) => write(kind, d.id, d.team, d.x, d.y, d.vx, d.vy, d.theta, d.w);

function simulate(name, redLeft, world, shot) {
  sim.setSide(redLeft);
  write('shot', name, redLeft ? 'LEFT' : 'RIGHT');
  world.forEach(d => writeDisc('disc', d));
  write('launch', shot.id, shot.team, shot.xMm, shot.yMm, shot.angle, shot.power, shot.spin);
  const position = { x: shot.xMm / 10, y: shot.yMm / 10, team: shot.team };
  const discs = [...world.map(d => ({ ...d })), sim.makeDisc(position, shot.angle, shot.power, shot.spin, shot.id)];
  const stats = { id: shot.id, distance: 0, bounces: 0, hits: 0 };
  let ticks = 0, settled = 0;
  while (settled <= 0.15) {
    settled = sim.advance(discs, sim.DT, config, stats) ? settled + sim.DT : 0;
    ticks++;
    if (ticks === 45) discs.forEach(d => writeDisc('tick45', d));
    if (ticks > 5400) throw new Error(`${name} did not settle`);
  }
  discs.forEach(d => { d.vx = d.vy = d.w = 0; });
  discs.forEach(d => writeDisc('final', d));
  const kept = sim.cleanWorld(discs);
  const score = sim.getScores(kept);
  write('result', ticks, stats.distance, stats.bounces, stats.hits, score[0], score[1], kept.map(d => d.id).join(','));
  return kept;
}

function randomShot(id, team, redLeft, world) {
  const left = team === 0 ? redLeft : !redLeft;
  for (;;) {
    const depth = between(35, 215);
    const xMm = round3(left ? depth : 2540 - depth), yMm = round3(between(35, 1235));
    if (!sim.clearAt({ x: xMm / 10, y: yMm / 10 }, world)) continue;
    const wild = random() < 0.35;
    const dx = (left ? 1840 - xMm : xMm - 700), dy = 635 - yMm;
    const aim = Math.atan2(dy, dx) * 180 / Math.PI;
    return { id, team, xMm, yMm,
      angle: round3(wild ? between(-88, 88) : Math.max(-88, Math.min(88, aim + between(-6, 6)))),
      power: round3(wild ? between(3, 100) : between(62, 92)),
      spin: round3(random() < 0.4 ? 0 : between(-360, 360)) };
  }
}

const single = (xMm, yMm, angle, power, spin) => ({ id: 1, team: 0, xMm, yMm, angle, power, spin });
simulate('straight', true, [], single(125, 635, 0, 70, 0));
simulate('minimum-power', true, [], single(125, 635, 0, 3, 0));
simulate('maximum-power-and-spin', true, [], single(125, 635, 0, 100, 360));
simulate('negative-spin', true, [], single(125, 635, 20, 100, -360));
simulate('steep-angle', true, [], single(125, 635, 88, 100, 180));
simulate('from-the-right', false, [], single(2415, 635, -30, 80, 90));

let id = 0;
for (let round = 1; round <= 8; round++) {
  const redLeft = round % 2 === 1;
  let world = [];
  for (let attempt = 0; attempt < 16; attempt++) {
    const team = (attempt + round + 1) % 2;
    world = simulate(`round-${round}-shot-${attempt + 1}`, redLeft, world, randomShot(++id, team, redLeft, world));
  }
}
writeFileSync(outputPath, lines.join('\n') + '\n');

let quiet = 0, settleTicks = 0;
while (quiet <= 0.15) { quiet += sim.DT; settleTicks++; }
const results = lines.filter(l => l.startsWith('result')).map(l => l.split('\t'));
console.log({ config, settleTicks, shots: results.length, withHits: results.filter(r => +r[4] > 0).length,
  withBounces: results.filter(r => +r[3] > 0).length, scored: results.filter(r => +r[5] + +r[6] > 0).length });
