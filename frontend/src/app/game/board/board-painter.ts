import { LaunchIntent, launchPosition } from '../state/launch-intent';
import { Disc, PerTeam, Side, TEAMS, TEAM_NAMES, Team, sideOf } from '../state/match-snapshot';
import {
  DISC_RADIUS_MM,
  FRAME_MM,
  LAUNCH_ZONE_MM,
  RUBBER_MM,
  TABLE_HEIGHT_MM,
  TABLE_WIDTH_MM,
  TARGET_OFFSET_MM,
  TARGET_RINGS,
  VIEW_OFFSET_MM,
  VIEW_WIDTH_MM,
} from './table';

/** Everything the board shows. */
export interface BoardScene {
  readonly redSide: Side;
  readonly discs: readonly Disc[];
  /** Movement that replaces `discs` while it knows a position. Without it, the scene is still. */
  readonly motion: { discsAt(nowMs: number): readonly Disc[] | null } | null;
  /** The disc being aimed, only during the turn of this player. */
  readonly aim: {
    readonly team: Team;
    readonly intent: LaunchIntent;
    readonly occupied: boolean;
    readonly lineMm: number;
  } | null;
}

type Context = CanvasRenderingContext2D;

const TEAM_COLORS: PerTeam<string> = { RED: '#c53d42', BLUE: '#2469ae' };
const DISC_LIGHT: PerTeam<string> = { RED: '#ee777b', BLUE: '#7ab7f3' };
const DISC_DARK: PerTeam<string> = { RED: '#8e262b', BLUE: '#17497a' };
const DISC_EDGE: PerTeam<string> = { RED: '#82282c', BLUE: '#193e65' };
const HANDLE: PerTeam<string> = { RED: '#ed676c', BLUE: '#56a4eb' };
const HANDLE_EDGE: PerTeam<string> = { RED: '#8b292d', BLUE: '#164a7e' };
const SURFACE = '#f3f3ee';
const INK = '#141820';
const FONT = 'system-ui, sans-serif';
const CENTER_Y = TABLE_HEIGHT_MM / 2;

/** Paints the whole board in table units. The visual identity comes from the simulator 0.3. */
export function paintBoard(ctx: Context, widthPx: number, scene: BoardScene): void {
  const scale = widthPx / VIEW_WIDTH_MM;
  ctx.setTransform(scale, 0, 0, scale, 0, 0);
  ctx.clearRect(0, 0, VIEW_WIDTH_MM, TABLE_HEIGHT_MM + 2 * VIEW_OFFSET_MM);
  ctx.translate(VIEW_OFFSET_MM, VIEW_OFFSET_MM);
  ctx.textAlign = 'center';
  ctx.textBaseline = 'middle';
  paintFrame(ctx);
  for (const team of TEAMS) {
    paintTeamHalf(ctx, team, sideOf(team, scene.redSide));
  }
  paintLines(ctx);
  if (scene.aim && !scene.aim.occupied) {
    paintAimLine(ctx, scene.aim, sideOf(scene.aim.team, scene.redSide));
  }
  for (const disc of scene.discs) {
    paintDisc(ctx, disc);
  }
  if (scene.aim) {
    paintAimedDisc(ctx, scene.aim, sideOf(scene.aim.team, scene.redSide));
  }
}

function paintFrame(ctx: Context): void {
  const wood = ctx.createLinearGradient(0, -FRAME_MM, 0, TABLE_HEIGHT_MM + FRAME_MM);
  wood.addColorStop(0, '#9f7753');
  wood.addColorStop(0.4, '#805638');
  wood.addColorStop(1, '#624028');
  ctx.fillStyle = wood;
  ctx.beginPath();
  ctx.roundRect(
    -FRAME_MM,
    -FRAME_MM,
    TABLE_WIDTH_MM + 2 * FRAME_MM,
    TABLE_HEIGHT_MM + 2 * FRAME_MM,
    20,
  );
  ctx.fill();
  ctx.fillStyle = '#181e25';
  ctx.fillRect(
    -RUBBER_MM,
    -RUBBER_MM,
    TABLE_WIDTH_MM + 2 * RUBBER_MM,
    TABLE_HEIGHT_MM + 2 * RUBBER_MM,
  );
  ctx.fillStyle = SURFACE;
  ctx.fillRect(0, 0, TABLE_WIDTH_MM, TABLE_HEIGHT_MM);
  ctx.font = `italic 900 49px ${FONT}`;
  ctx.fillText('LOOP ARENA', TABLE_WIDTH_MM / 2, TABLE_HEIGHT_MM + 68);
}

function paintTeamHalf(ctx: Context, team: Team, side: Side): void {
  const left = side === 'LEFT';
  ctx.fillStyle = `${TEAM_COLORS[team]}27`;
  ctx.fillRect(left ? 0 : TABLE_WIDTH_MM - LAUNCH_ZONE_MM, 0, LAUNCH_ZONE_MM, TABLE_HEIGHT_MM);

  const targetX = left ? TARGET_OFFSET_MM : TABLE_WIDTH_MM - TARGET_OFFSET_MM;
  const ringColors = { 1: TEAM_COLORS[team], 2: '#f9f9f5', 3: TEAM_COLORS[team], 5: '#ffd033' };
  const textColors = { 1: SURFACE, 2: '#43505e', 3: SURFACE, 5: INK };
  for (const { radiusMm, points } of TARGET_RINGS) {
    circle(ctx, targetX, CENTER_Y, radiusMm, ringColors[points]);
    ctx.fillStyle = textColors[points];
    ctx.font = `bold ${points === 5 ? '43' : '31'}px ${FONT}`;
    ctx.fillText(String(points), targetX, points === 5 ? CENTER_Y : CENTER_Y - radiusMm + 50);
  }

  ctx.save();
  ctx.translate(left ? 60 : TABLE_WIDTH_MM - 60, CENTER_Y);
  ctx.rotate(left ? -Math.PI / 2 : Math.PI / 2);
  ctx.fillStyle = '#525962';
  ctx.font = `bold 34px ${FONT}`;
  ctx.fillText(`LANÇAMENTO ${TEAM_NAMES[team].toUpperCase()}`, 0, 0);
  ctx.restore();
}

function paintLines(ctx: Context): void {
  ctx.strokeStyle = '#8d9499';
  ctx.lineWidth = 2.5;
  line(ctx, TABLE_WIDTH_MM / 2, 0, TABLE_WIDTH_MM / 2, TABLE_HEIGHT_MM);
  ctx.setLineDash([16, 15]);
  for (const x of [LAUNCH_ZONE_MM, TABLE_WIDTH_MM - LAUNCH_ZONE_MM]) {
    line(ctx, x, 0, x, TABLE_HEIGHT_MM);
  }
  ctx.setLineDash([]);
}

/** Straight line in the initial direction, cut at the edge of the table. */
function paintAimLine(ctx: Context, aim: NonNullable<BoardScene['aim']>, side: Side): void {
  const from = launchPosition(aim.intent, side);
  const angle = (aim.intent.angleDeg * Math.PI) / 180;
  const forward = side === 'LEFT' ? 1 : -1;
  ctx.save();
  ctx.beginPath();
  ctx.rect(0, 0, TABLE_WIDTH_MM, TABLE_HEIGHT_MM);
  ctx.clip();
  ctx.strokeStyle = '#313e50';
  ctx.lineWidth = 9;
  line(
    ctx,
    from.xMm,
    from.yMm,
    from.xMm + forward * Math.cos(angle) * aim.lineMm,
    from.yMm + Math.sin(angle) * aim.lineMm,
  );
  ctx.restore();
}

function paintAimedDisc(ctx: Context, aim: NonNullable<BoardScene['aim']>, side: Side): void {
  const position = launchPosition(aim.intent, side);
  ctx.globalAlpha = 0.72;
  paintDisc(ctx, { ...position, team: aim.team, angleDeg: side === 'LEFT' ? 0 : 180 });
  ctx.globalAlpha = 1;
  ctx.beginPath();
  ctx.arc(position.xMm, position.yMm, DISC_RADIUS_MM + 9, 0, Math.PI * 2);
  ctx.strokeStyle = aim.occupied ? '#c53d42' : INK;
  ctx.lineWidth = aim.occupied ? 8 : 4;
  ctx.stroke();
}

function paintDisc(ctx: Context, disc: Omit<Disc, 'id'>): void {
  const { team } = disc;
  ctx.save();
  ctx.translate(disc.xMm, disc.yMm);
  circle(ctx, 1.3, 4.5, DISC_RADIUS_MM + 1.8, '#15192248');
  circle(ctx, 0, 0, DISC_RADIUS_MM, '#d3d7d9', '#666b73');
  const body = ctx.createRadialGradient(-9, -11.5, 1, 0, 0, DISC_RADIUS_MM);
  body.addColorStop(0, DISC_LIGHT[team]);
  body.addColorStop(0.65, TEAM_COLORS[team]);
  body.addColorStop(1, DISC_DARK[team]);
  circle(ctx, 0, -0.6, DISC_RADIUS_MM - 1.3, body, DISC_EDGE[team]);
  paintHandle(ctx, disc);
  // The letter tells the teams apart without relying on color.
  circle(ctx, 26, -27, 17, INK);
  ctx.fillStyle = SURFACE;
  ctx.font = `bold 25px ${FONT}`;
  ctx.fillText(TEAM_NAMES[team].charAt(0), 26, -26);
  ctx.restore();
}

function paintHandle(ctx: Context, disc: Omit<Disc, 'id'>): void {
  ctx.save();
  ctx.rotate((disc.angleDeg * Math.PI) / 180);
  ctx.lineCap = 'round';
  ctx.strokeStyle = HANDLE_EDGE[disc.team];
  ctx.lineWidth = 12.2;
  line(ctx, -20.5, -1.4, 20.5, -1.4);
  ctx.strokeStyle = HANDLE[disc.team];
  ctx.lineWidth = 8.3;
  line(ctx, -20.5, -1.4, 20.5, -1.4);
  ctx.strokeStyle = '#ffffff80';
  ctx.lineWidth = 2.2;
  line(ctx, -20.5, -1.4, 20.5, -1.4);
  ctx.restore();
}

function line(ctx: Context, x1: number, y1: number, x2: number, y2: number): void {
  ctx.beginPath();
  ctx.moveTo(x1, y1);
  ctx.lineTo(x2, y2);
  ctx.stroke();
}

function circle(
  ctx: Context,
  x: number,
  y: number,
  radius: number,
  fill: string | CanvasGradient,
  stroke?: string,
): void {
  ctx.beginPath();
  ctx.arc(x, y, radius, 0, Math.PI * 2);
  ctx.fillStyle = fill;
  ctx.fill();
  if (stroke) {
    ctx.strokeStyle = stroke;
    ctx.lineWidth = 1.5;
    ctx.stroke();
  }
}
