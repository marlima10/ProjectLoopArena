import {
  Component,
  DestroyRef,
  ElementRef,
  afterNextRender,
  computed,
  effect,
  inject,
  input,
  output,
  viewChild,
} from '@angular/core';
import { LaunchIntent } from '../state/launch-intent';
import { TEAMS, TEAM_NAMES, sideOf } from '../state/match-snapshot';
import { BoardScene, paintBoard } from './board-painter';
import { aimTowards, grabsDisc, placeAt } from './pointer-aim';
import { VIEW_HEIGHT_MM, VIEW_WIDTH_MM, toTable } from './table';

/**
 * Table on a canvas. It repaints once per animation frame at most, and only when the scene or size changes or while
 * a shot is moving. The movement stays out of the change detection of Angular.
 */
@Component({
  selector: 'app-board',
  template: `
    <canvas
      #canvas
      role="img"
      [style.aspect-ratio]="aspectRatio"
      [attr.aria-label]="description()"
      [class.aiming]="scene().aim"
      (pointerdown)="press($event)"
      (pointermove)="drag($event)"
      (pointerup)="release($event)"
      (pointercancel)="cancel($event)"
    ></canvas>
  `,
  styles: `
    canvas {
      display: block;
      width: 100%;
    }

    /* Outside the turn of the player, a finger on the table scrolls the page. */
    .aiming {
      cursor: crosshair;
      touch-action: none;
    }
  `,
})
export class Board {
  readonly scene = input.required<BoardScene>();
  readonly intentChange = output<Partial<LaunchIntent>>();

  private readonly canvas = viewChild.required<ElementRef<HTMLCanvasElement>>('canvas');
  private readonly destroyed = inject(DestroyRef);
  private nextFrame: number | null = null;
  private gesture: { pointerId: number; onDisc: boolean; aimed: boolean } | null = null;

  protected readonly aspectRatio = VIEW_WIDTH_MM / VIEW_HEIGHT_MM;
  protected readonly description = computed(() => {
    const { redSide, discs } = this.scene();
    const teams = TEAMS.map((team) => {
      const count = discs.filter((disc) => disc.team === team).length;
      const side = sideOf(team, redSide) === 'LEFT' ? 'à esquerda' : 'à direita';
      return `${TEAM_NAMES[team]} ${side}, ${String(count)} ${count === 1 ? 'disco' : 'discos'}`;
    });
    return `Mesa do Loop Arena. ${teams.join('. ')}.`;
  });

  constructor() {
    effect(() => {
      this.scene();
      this.requestPaint();
    });
    afterNextRender(() => {
      const resized = new ResizeObserver(() => this.requestPaint());
      resized.observe(this.canvas().nativeElement);
      this.destroyed.onDestroy(() => resized.disconnect());
    });
    this.destroyed.onDestroy(() => {
      if (this.nextFrame !== null) {
        cancelAnimationFrame(this.nextFrame);
      }
    });
  }

  protected press(event: PointerEvent): void {
    const aim = this.scene().aim;
    if (!aim || this.gesture || event.button !== 0) {
      return;
    }
    const canvas = this.canvas().nativeElement;
    const mmPerPixel = VIEW_WIDTH_MM / canvas.getBoundingClientRect().width;
    const side = sideOf(aim.team, this.scene().redSide);
    const onDisc = grabsDisc(this.pointOf(event), aim.intent, side, mmPerPixel);
    this.gesture = { pointerId: event.pointerId, onDisc, aimed: false };
    canvas.setPointerCapture(event.pointerId);
  }

  protected drag(event: PointerEvent): void {
    const aim = this.scene().aim;
    if (!aim || !this.gesture?.onDisc || this.gesture.pointerId !== event.pointerId) {
      return;
    }
    const side = sideOf(aim.team, this.scene().redSide);
    const change = aimTowards(this.pointOf(event), aim.intent, side);
    if (change) {
      this.gesture.aimed = true;
      this.intentChange.emit(change);
    }
  }

  /** A touch without a drag moves the disc. Nothing is launched here: that takes the launch button. */
  protected release(event: PointerEvent): void {
    if (this.gesture?.pointerId !== event.pointerId) {
      return;
    }
    const { aimed } = this.gesture;
    this.gesture = null;
    const aim = this.scene().aim;
    const change =
      aim && !aimed ? placeAt(this.pointOf(event), sideOf(aim.team, this.scene().redSide)) : null;
    if (change) {
      this.intentChange.emit(change);
    }
  }

  protected cancel(event: PointerEvent): void {
    if (this.gesture?.pointerId === event.pointerId) {
      this.gesture = null;
    }
  }

  private pointOf(event: PointerEvent) {
    return toTable(
      event.clientX,
      event.clientY,
      this.canvas().nativeElement.getBoundingClientRect(),
    );
  }

  private requestPaint(): void {
    this.nextFrame ??= requestAnimationFrame(() => {
      this.nextFrame = null;
      this.paint();
      if (this.scene().motion) {
        this.requestPaint();
      }
    });
  }

  private paint(): void {
    const canvas = this.canvas().nativeElement;
    const ctx = canvas.getContext('2d');
    const width = Math.round(canvas.clientWidth * devicePixelRatio);
    if (!ctx || width === 0) {
      return;
    }
    const height = Math.round((width * VIEW_HEIGHT_MM) / VIEW_WIDTH_MM);
    if (canvas.width !== width || canvas.height !== height) {
      canvas.width = width;
      canvas.height = height;
    }
    const scene = this.scene();
    paintBoard(ctx, width, {
      ...scene,
      discs: scene.motion?.discsAt(performance.now()) ?? scene.discs,
    });
  }
}
