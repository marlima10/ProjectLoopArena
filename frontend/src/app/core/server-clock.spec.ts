import { ServerClock } from './server-clock';

describe('ServerClock', () => {
  let clock: ServerClock;

  beforeEach(() => {
    vi.useFakeTimers();
    clock = new ServerClock();
  });
  afterEach(() => vi.useRealTimers());

  it('knows nothing before the server tells its time', () => {
    expect(clock.msUntil('2026-12-30T14:00:45Z')).toBeNull();
  });

  it('counts from the time of the server, whatever the local clock says', () => {
    vi.setSystemTime('2001-01-01T00:00:00Z');
    clock.observe('2026-12-30T14:00:00Z');
    vi.advanceTimersByTime(5_000);

    expect(clock.msUntil('2026-12-30T14:00:45Z')).toBeCloseTo(40_000);
  });

  it('ignores an instant that took longer to arrive', () => {
    clock.observe('2026-12-30T14:00:10Z');
    vi.advanceTimersByTime(3_000);
    clock.observe('2026-12-30T14:00:10Z');
    expect(clock.msUntil('2026-12-30T14:00:45Z')).toBeCloseTo(32_000);

    clock.observe('2026-12-30T14:00:14Z');
    expect(clock.msUntil('2026-12-30T14:00:45Z')).toBeCloseTo(31_000);
  });

  it('accepts an earlier time after a reset', () => {
    clock.observe('2026-12-30T14:00:10Z');
    clock.reset();
    clock.observe('2026-12-30T14:00:00Z');

    expect(clock.msUntil('2026-12-30T14:00:45Z')).toBeCloseTo(45_000);
  });
});
