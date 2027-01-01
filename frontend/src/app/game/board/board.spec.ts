import { ComponentFixture, TestBed } from '@angular/core/testing';
import { FakeResizeObserver, recordingContext } from '../../testing/canvas';
import { LaunchIntent, NEUTRAL_INTENT, looksOccupied } from '../state/launch-intent';
import { Board } from './board';
import { BoardScene, paintBoard } from './board-painter';
import { VIEW_HEIGHT_MM, VIEW_OFFSET_MM, VIEW_WIDTH_MM } from './table';

const AIM = { team: 'RED', intent: NEUTRAL_INTENT, occupied: false, lineMm: 250 } as const;
const SCENE: BoardScene = { redSide: 'LEFT', discs: [], motion: null, aim: AIM };
const AIM_COLOR = '#313e50';

describe('paintBoard', () => {
  function aimLine(scene: BoardScene): unknown[] {
    const { ctx, calls } = recordingContext();
    paintBoard(ctx, VIEW_WIDTH_MM, scene);
    return calls
      .filter(({ name, strokeStyle }) => strokeStyle === AIM_COLOR && /^(move|line)To$/.test(name))
      .map(({ args }) => args);
  }

  it('draws a single line of 250 mm in the initial direction', () => {
    expect(aimLine(SCENE)).toEqual([
      [125, 635],
      [375, 635],
    ]);
  });

  it('mirrors the direction for the team on the right', () => {
    const intent = { ...NEUTRAL_INTENT, angleDeg: 30 };
    const [from, to] = aimLine({ ...SCENE, aim: { ...AIM, team: 'BLUE', intent } }) as number[][];

    expect(from).toEqual([2415, 635]);
    expect(to[0]).toBeCloseTo(2415 - 250 * Math.cos(Math.PI / 6));
    expect(to[1]).toBeCloseTo(635 + 125);
  });

  it('uses the configured length', () => {
    expect(aimLine({ ...SCENE, aim: { ...AIM, lineMm: 150 } })[1]).toEqual([275, 635]);
  });

  it('draws no line outside the turn of the player', () => {
    expect(aimLine({ ...SCENE, aim: null })).toEqual([]);
  });

  it('identifies each team by text', () => {
    const { ctx, calls } = recordingContext();
    const disc = { xMm: 1840, yMm: 635, angleDeg: 0 };
    paintBoard(ctx, 1000, {
      redSide: 'RIGHT',
      discs: [
        { ...disc, id: 'a', team: 'RED' },
        { ...disc, id: 'b', team: 'BLUE' },
      ],
      motion: null,
      aim: null,
    });
    const texts = calls.filter(({ name }) => name === 'fillText').map(({ args }) => args[0]);

    expect(texts).toEqual(
      expect.arrayContaining(['V', 'A', 'LANÇAMENTO VERMELHO', 'LANÇAMENTO AZUL']),
    );
  });
});

describe('looksOccupied', () => {
  it.each([
    [70.5, false],
    [70.4, true],
  ])('compares the distance of %d mm with the clearance', (distance, occupied) => {
    const disc = { id: 'a', team: 'BLUE', xMm: 125 + distance, yMm: 635, angleDeg: 0 } as const;

    expect(looksOccupied(NEUTRAL_INTENT, 'LEFT', [disc])).toBe(occupied);
  });
});

describe('Board', () => {
  let fixture: ComponentFixture<Board>;
  let canvas: HTMLCanvasElement;
  let changes: Partial<LaunchIntent>[];

  beforeEach(async () => {
    vi.stubGlobal('ResizeObserver', FakeResizeObserver);
    // One pixel per millimeter.
    vi.spyOn(HTMLCanvasElement.prototype, 'getBoundingClientRect').mockReturnValue(
      new DOMRect(0, 0, VIEW_WIDTH_MM, VIEW_HEIGHT_MM),
    );
    vi.spyOn(HTMLCanvasElement.prototype, 'clientWidth', 'get').mockReturnValue(1000);
    HTMLCanvasElement.prototype.setPointerCapture = () => undefined;
    fixture = TestBed.createComponent(Board);
    changes = [];
    fixture.componentInstance.intentChange.subscribe((change) => changes.push(change));
    await show(SCENE);
    canvas = (fixture.nativeElement as HTMLElement).querySelector('canvas') as HTMLCanvasElement;
  });

  afterEach(() => {
    fixture.destroy();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  async function show(scene: BoardScene): Promise<void> {
    fixture.componentRef.setInput('scene', scene);
    await fixture.whenStable();
  }

  function pointer(type: string, xMm: number, yMm: number, pointerId = 1): void {
    canvas.dispatchEvent(
      new PointerEvent(type, {
        pointerId,
        clientX: xMm + VIEW_OFFSET_MM,
        clientY: yMm + VIEW_OFFSET_MM,
      }),
    );
  }

  it('places the disc where the player touches their own zone', () => {
    pointer('pointerdown', 60, 300);
    pointer('pointerup', 60, 300);

    expect(changes).toEqual([{ depthMm: 60, lateralMm: 300 }]);
  });

  it('keeps the whole disc inside the zone', () => {
    pointer('pointerdown', 248, 2);
    pointer('pointerup', 248, 2);

    expect(changes).toEqual([{ depthMm: 215, lateralMm: 35 }]);
  });

  it('ignores a touch outside the zone of the player', () => {
    pointer('pointerdown', 2500, 635);
    pointer('pointerup', 2500, 635);

    expect(changes).toEqual([]);
  });

  it('aims by dragging from the disc, without launching', () => {
    pointer('pointerdown', 125, 635);
    pointer('pointermove', 325, 835);
    pointer('pointerup', 325, 835);

    expect(changes).toEqual([{ angleDeg: 45, powerPct: 42.4 }]);
  });

  it('limits a drag backwards and ignores another finger', () => {
    pointer('pointerdown', 125, 635);
    pointer('pointermove', 900, 635, 2);
    pointer('pointermove', 0, 1270);

    expect(changes).toEqual([{ angleDeg: 88, powerPct: 97.1 }]);
  });

  it('does nothing outside the turn of the player', async () => {
    await show({ ...SCENE, motion: null, aim: null });
    pointer('pointerdown', 60, 300);
    pointer('pointerup', 60, 300);

    expect(changes).toEqual([]);
  });

  it('describes the table in text', async () => {
    const disc = { id: 'a', team: 'BLUE', xMm: 900, yMm: 635, angleDeg: 0 } as const;
    await show({ redSide: 'RIGHT', discs: [disc], motion: null, aim: null });

    expect(canvas.getAttribute('aria-label')).toBe(
      'Mesa do Loop Arena. Vermelho à direita, 0 discos. Azul à esquerda, 1 disco.',
    );
  });

  it('paints once per frame, however many times the scene changes', async () => {
    const { ctx, calls } = recordingContext();
    vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(ctx);
    await new Promise((resolve) => requestAnimationFrame(resolve));
    calls.length = 0;

    await show({ ...SCENE, motion: null, aim: null });
    await show(SCENE);
    await new Promise((resolve) => requestAnimationFrame(resolve));

    expect(calls.filter(({ name }) => name === 'clearRect').length).toBeLessThanOrEqual(2);
    expect(canvas.width).toBe(1000 * devicePixelRatio);
  });

  it('follows a shot without new scenes, and stops with it', async () => {
    const { ctx, calls } = recordingContext();
    vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(ctx);
    const nextPaint = () => new Promise((resolve) => requestAnimationFrame(resolve));
    const painted = (xMm: number) =>
      calls.some(({ name, args }) => name === 'translate' && args[0] === xMm);
    const disc = { id: 'a', team: 'BLUE', xMm: 900, yMm: 635, angleDeg: 0 } as const;
    let xMm: number | null = null;
    const motion = { discsAt: () => (xMm === null ? null : [{ ...disc, xMm }]) };

    await show({ ...SCENE, aim: null, discs: [disc], motion });
    await nextPaint();
    expect(painted(900)).toBe(true);

    xMm = 950;
    await nextPaint();
    await nextPaint();
    expect(painted(950)).toBe(true);

    await show({ ...SCENE, aim: null, discs: [disc], motion: null });
    await nextPaint();
    calls.length = 0;
    await nextPaint();
    expect(calls).toEqual([]);
  });
});
