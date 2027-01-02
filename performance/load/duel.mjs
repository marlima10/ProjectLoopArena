import { randomUUID } from 'node:crypto';
import { setTimeout as sleep } from 'node:timers/promises';
import { between, chooseLaunch, seededRandom } from './launch.mjs';

/** When the interface reads the match again after subscribing (frontend/src/app/core/realtime.ts). */
const CONFIRMATION_READS_MS = [1_500, 6_000, 20_000];
/** The opponent reads the match in the middle of some shots, like someone who opens the page at that moment. */
const READ_DURING_SHOT_MS = 1_000;
/** Longer than the longest shot the rules allow. */
const END_LIMIT_MS = 40_000;

/** Two players who play matches one after the other, until they are told to stop. */
export class Duel {
  constructor(owner, guest, { seed, thinkMs }, samples, onFailure) {
    this.players = [owner, guest];
    this.random = seededRandom(seed);
    this.thinkMs = thinkMs;
    this.samples = samples;
    this.onFailure = onFailure;
    this.stopping = false;
    this.timers = new Set();
  }

  async start() {
    const [owner, guest] = this.players;
    await Promise.all(this.players.map((player) => player.connect(this.onFailure)));
    const room = await owner.call('POST', '/rooms', { name: 'Sala de medida', visibility: 'PRIVATE', mode: 'SINGLE' });
    this.roomId = room.id;
    await guest.call('POST', `/rooms/${room.id}/join`, { inviteCode: room.inviteCode });
    await this.startMatch();
  }

  async startMatch() {
    for (const player of this.players) {
      await player.call('PUT', `/rooms/${this.roomId}/ready`, { ready: true });
    }
    const match = await this.players[0].call('POST', `/rooms/${this.roomId}/start`);
    this.matchId = match.matchId;
    this.redSide = match.redSide;
    this.discs = [];
    this.turnVersion = -1;
    this.inFlight = false;
    this.ended = Promise.withResolvers();
    await Promise.all(this.players.map((player) => this.watch(player)));
  }

  async watch(player) {
    const last = { shotId: null };
    player.subscribe(this.topic('events'), (event) => this.guard(() => this.onEvent(player, event)));
    player.subscribe(this.topic('frames'), (frame) => this.onFrame(last, frame));
    const snapshot = await this.read(player);
    const { playerId } = snapshot.players.find(({ team }) => team === snapshot.turnTeam) ?? {};
    if (snapshot.phase === 'AIMING' && playerId === player.playerId) {
      this.takeTurn(player, snapshot.turnTeam, snapshot.stateVersion);
    }
    CONFIRMATION_READS_MS.forEach((ms) => this.later(ms, () => this.read(player)));
  }

  /** Both players receive every event; what changes the shared state is applied by whoever gets it first. */
  onEvent(player, { type, stateVersion, payload }) {
    switch (type) {
      case 'ROUND_STARTED':
        this.redSide = payload.redSide;
        this.discs = [];
        break;
      case 'TURN_STARTED':
        if (payload.playerId === player.playerId) {
          this.takeTurn(player, payload.team, stateVersion);
        }
        break;
      case 'SHOT_STARTED':
        if (player !== this.shooter) {
          this.later(READ_DURING_SHOT_MS, () => this.read(player));
        }
        break;
      case 'SHOT_SETTLED':
      case 'SHOT_VOIDED':
        this.discs = payload.discs;
        this.inFlight = false;
        this.later(0, () => this.read(player));
        break;
      case 'TURN_EXPIRED':
        throw new Error('Um turno expirou: o gerador ou o servidor atrasou.');
      case 'ROUND_FINISHED':
        if (payload.intervalEndsAt) {
          this.later(this.pause(), () => this.readyForNextRound(player));
        }
        break;
      case 'MATCH_FINISHED':
        if (player === this.players[0]) {
          this.onMatchEnd();
        }
        break;
    }
  }

  takeTurn(player, team, stateVersion) {
    // The snapshot and the event may tell the same turn.
    if (stateVersion > this.turnVersion) {
      this.turnVersion = stateVersion;
      this.later(this.pause(), () => this.launch(player, team, stateVersion));
    }
  }

  async launch(player, team, expectedStateVersion) {
    const side = (team === 'RED') === (this.redSide === 'LEFT') ? 'LEFT' : 'RIGHT';
    const launch = chooseLaunch(this.random, side, this.discs);
    this.inFlight = true;
    this.shooter = player;
    await player.call('POST', `/matches/${this.matchId}/shots`, {
      commandId: randomUUID(),
      expectedStateVersion,
      ...launch,
    });
  }

  /** Delay and interval are different things: see docs/DESEMPENHO.md. */
  onFrame(last, { shotId, frameSeq, tick, serverTime }) {
    const now = performance.now();
    const sample = { delayMs: Date.now() - Date.parse(serverTime) };
    if (shotId === last.shotId) {
      sample.intervalMs = now - last.receivedAt;
      sample.plannedMs = ((tick - last.tick) * 1000) / 180;
      sample.missing = frameSeq - last.frameSeq - 1;
    } else {
      sample.missing = frameSeq - 1;
    }
    Object.assign(last, { shotId, frameSeq, tick, receivedAt: now });
    this.samples.add('frame', sample);
  }

  async readyForNextRound(player) {
    const { roundNumber, phase } = await this.read(player);
    if (phase === 'ROUND_INTERVAL') {
      await player.call('PUT', `/matches/${this.matchId}/round-ready`, { roundNumber });
    }
  }

  onMatchEnd() {
    this.ended.resolve();
    this.cancelTimers();
    this.players.forEach((player) => ['events', 'frames'].forEach((name) => player.unsubscribe(this.topic(name))));
    if (!this.stopping) {
      this.later(this.pause(), () => this.startMatch());
    }
  }

  /** Lets the shot in progress finish, ends the match and leaves everything as it was. */
  async stop() {
    this.stopping = true;
    this.cancelTimers();
    const limit = Date.now() + END_LIMIT_MS;
    while (this.inFlight && Date.now() < limit) {
      await sleep(100);
    }
    this.cancelTimers();
    const [owner] = this.players;
    if ((await this.read(owner)).phase !== 'FINISHED') {
      await owner.call('POST', `/matches/${this.matchId}/resign`);
    }
    await Promise.race([this.ended.promise, sleep(END_LIMIT_MS, null, { ref: false })]);
    for (const player of this.players) {
      await player.call('DELETE', `/rooms/${this.roomId}/members/me`);
      player.disconnect();
    }
  }

  read(player) {
    return player.call('GET', `/matches/${this.matchId}`);
  }

  topic(name) {
    return `/topic/matches/${this.matchId}/${name}`;
  }

  pause() {
    return between(this.random, ...this.thinkMs);
  }

  later(ms, action) {
    if (this.stopping) {
      return;
    }
    const timer = setTimeout(() => {
      this.timers.delete(timer);
      this.guard(action);
    }, ms);
    this.timers.add(timer);
  }

  cancelTimers() {
    this.timers.forEach(clearTimeout);
    this.timers.clear();
  }

  async guard(action) {
    try {
      await action();
    } catch (error) {
      this.onFailure(error);
    }
  }
}
