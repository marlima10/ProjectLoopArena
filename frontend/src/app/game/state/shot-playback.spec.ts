import { Disc } from './match-snapshot';
import { ShotPlayback } from './shot-playback';

/** One frame each 50 ms; the movement is shown 100 ms later. */
describe('ShotPlayback', () => {
  const disc = (xMm: number, angleDeg = 0, id = 'd1'): Disc => ({
    id,
    team: 'RED',
    xMm,
    yMm: 2 * xMm,
    angleDeg,
  });

  function playbackOf(...frames: [frameSeq: number, arrivedAt: number, discs: Disc[]][]) {
    const playback = new ShotPlayback('shot');
    frames.forEach(([frameSeq, arrivedAt, discs]) =>
      playback.add(
        { shotId: 'shot', stateVersion: 5, frameSeq, tick: frameSeq * 9, discs },
        arrivedAt,
      ),
    );
    return playback;
  }

  it('knows no position before the first frame', () => {
    expect(playbackOf().discsAt(0)).toBeNull();
  });

  it('moves between two frames by their ticks', () => {
    const playback = playbackOf([1, 1000, [disc(0)]], [2, 1050, [disc(100)]]);

    expect(playback.discsAt(1000)).toEqual([disc(0)]);
    expect(playback.discsAt(1125)?.[0].xMm).toBeCloseTo(50);
    expect(playback.discsAt(1125)?.[0].yMm).toBeCloseTo(100);
  });

  it('keeps the speed when frames are missing or arrive late', () => {
    const playback = playbackOf([1, 1000, [disc(0)]], [5, 1290, [disc(400)]]);

    expect(playback.discsAt(1150)?.[0].xMm).toBeCloseTo(100);
    expect(playback.discsAt(1250)?.[0].xMm).toBeCloseTo(300);
  });

  it('stops at the last frame instead of guessing the rest', () => {
    const playback = playbackOf([1, 1000, [disc(0)]], [2, 1050, [disc(100)]]);

    expect(playback.discsAt(9000)).toEqual([disc(100)]);
    expect(playback.discsAt(9050)).toEqual([disc(100)]);
  });

  it('keeps only the latest frames while nothing is painted, as in a hidden tab', () => {
    const playback = new ShotPlayback('shot');
    for (let frameSeq = 1; frameSeq <= 600; frameSeq++) {
      playback.add(
        { shotId: 'shot', stateVersion: 5, frameSeq, tick: frameSeq * 9, discs: [disc(frameSeq)] },
        frameSeq * 50,
      );
    }

    expect(playback.discsAt(0)?.[0].xMm).toBeGreaterThan(500);
    expect(playback.discsAt(60_000)?.[0].xMm).toBe(600);
  });

  it('turns by the shortest way', () => {
    const playback = playbackOf([1, 1000, [disc(0, 170)]], [2, 1050, [disc(0, -170)]]);

    expect(playback.discsAt(1125)?.[0].angleDeg).toBeCloseTo(180);
  });
});
