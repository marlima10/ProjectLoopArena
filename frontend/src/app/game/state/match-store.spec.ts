import { HttpErrorResponse } from '@angular/common/http';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Subject } from 'rxjs';
import { Session } from '../../auth/session';
import { MATCH_ID, ME, matchOf } from '../../testing/fixtures';
import { MatchApi, ShotCommand } from './match-api';
import { MatchFeed, MatchUpdate } from './match-feed';
import { MatchSnapshot } from './match-snapshot';
import { MatchStore } from './match-store';

/** What the player sent and what the store does with each answer, in any order. */
describe('MatchStore launch', () => {
  let store: MatchStore;
  let feed: Subject<MatchUpdate>;
  let sent: { command: ShotCommand; answer: Subject<unknown> }[];

  beforeEach(() => {
    vi.useFakeTimers();
    sent = [];
    TestBed.configureTestingModule({
      providers: [
        MatchStore,
        { provide: Session, useValue: { playerId: signal(ME.playerId) } },
        { provide: MatchFeed, useValue: { watch: () => (feed = new Subject()) } },
        {
          provide: MatchApi,
          useValue: {
            launch: (_matchId: string, command: ShotCommand) => {
              const answer = new Subject<unknown>();
              sent.push({ command, answer });
              return answer;
            },
          },
        },
      ],
    });
    store = TestBed.inject(MatchStore);
    store.follow(MATCH_ID);
    show();
  });

  afterEach(() => {
    TestBed.resetTestingModule();
    vi.useRealTimers();
  });

  const show = (changes: Partial<MatchSnapshot> = {}) => feed.next({ value: matchOf(changes) });

  async function fail(index: number, status: number, code: string | null = null): Promise<void> {
    sent[index].answer.error(new HttpErrorResponse({ status, error: code && { code } }));
    await vi.advanceTimersByTimeAsync(0);
  }

  it('repeats exactly the same command, whatever the player tries to change meanwhile', async () => {
    store.aim({ angleDeg: 12 });
    void store.launch();
    await fail(0, 0);
    store.aim({ angleDeg: -30 });
    show();
    void store.launch();

    expect(sent).toHaveLength(2);
    expect(sent[1].command).toEqual(sent[0].command);
    expect(sent[1].command.angleDeg).toBe(12);
  });

  it('treats an answer that never comes as lost', async () => {
    void store.launch();
    await vi.advanceTimersByTimeAsync(9_999);
    expect(store.shotStatus()).toBe('sending');
    await vi.advanceTimersByTimeAsync(1);

    expect(store.shotStatus()).toBe('unanswered');
    expect(store.canLaunch()).toBe(true);
  });

  it('never sends by itself', async () => {
    void store.launch();
    await fail(0, 0);
    show();
    await vi.advanceTimersByTimeAsync(60_000);

    expect(sent).toHaveLength(1);
  });

  it.each([
    [401, 'UNAUTHENTICATED'],
    [403, 'CSRF_INVALID'],
    [429, 'RATE_LIMITED'],
    [503, 'SIMULATION_BUSY'],
  ])(
    'keeps the command after %i, which does not tell if an earlier one was accepted',
    async (status, code) => {
      void store.launch();
      await fail(0, 0);
      void store.launch();
      await fail(1, status, code);
      void store.launch();

      expect(sent[2].command).toEqual(sent[0].command);
    },
  );

  it('uses another command after the server refused the first one', async () => {
    void store.launch();
    await fail(0, 409, 'DISC_OVERLAP');
    void store.launch();

    expect(sent[1].command.commandId).not.toBe(sent[0].command.commandId);
  });

  it('does not take a lost command to another turn', async () => {
    void store.launch();
    await fail(0, 0);
    show({ stateVersion: 5, turnTeam: 'BLUE', deadlineAt: '2026-12-30T14:01:30Z' });
    expect(store.canLaunch()).toBe(false);
    void store.launch();
    expect(sent).toHaveLength(1);

    show({ stateVersion: 7, deadlineAt: '2026-12-30T14:02:15Z' });
    void store.launch();
    expect(sent[1].command).toMatchObject({ expectedStateVersion: 7, angleDeg: 0 });
    expect(sent[1].command.commandId).not.toBe(sent[0].command.commandId);
  });

  it.each([
    ['a lost answer', 0, null],
    ['a refusal', 409, 'DEADLINE_EXPIRED'],
  ])('ignores %s that comes after the official state moved on', async (_case, status, code) => {
    void store.launch();
    show({ stateVersion: 6, deadlineAt: '2026-12-30T14:02:15Z' });
    expect(store.canAim()).toBe(true);
    await fail(0, status, code);

    expect(store.notice()).toBeNull();
    expect(store.shotStatus()).toBeNull();
    expect(store.canAim()).toBe(true);
  });

  it('does not let a late acceptance block the next turn', async () => {
    void store.launch();
    show({ stateVersion: 6, deadlineAt: '2026-12-30T14:02:15Z' });
    void store.launch();
    sent[0].answer.next({ status: 'SETTLED' });
    await vi.advanceTimersByTimeAsync(0);

    expect(store.shotStatus()).toBe('sending');
    await fail(1, 0);
    expect(store.shotStatus()).toBe('unanswered');
  });
});
