import { LaunchIntent, launchPosition, limitIntent } from '../state/launch-intent';
import { Side } from '../state/match-snapshot';
import { LAUNCH_ZONE_MM, Point, TABLE_HEIGHT_MM, TABLE_WIDTH_MM } from './table';

const GRAB_RADIUS_MM = 90;
const MIN_TOUCH_RADIUS_PX = 22;
const DRAG_START_MM = 20;
const POWER_PCT_PER_MM = 0.15;

/** Whether the pointer is on the disc. On small screens the area grows to fit a finger. */
export function grabsDisc(
  pointer: Point,
  intent: LaunchIntent,
  side: Side,
  mmPerPixel: number,
): boolean {
  const disc = launchPosition(intent, side);
  const radius = Math.max(GRAB_RADIUS_MM, MIN_TOUCH_RADIUS_PX * mmPerPixel);
  return Math.hypot(pointer.xMm - disc.xMm, pointer.yMm - disc.yMm) <= radius;
}

/** Places the disc where the player touched, if it was inside their own launch zone. */
export function placeAt(pointer: Point, side: Side): Partial<LaunchIntent> | null {
  const depthMm = side === 'LEFT' ? pointer.xMm : TABLE_WIDTH_MM - pointer.xMm;
  const inZone =
    depthMm >= 0 && depthMm <= LAUNCH_ZONE_MM && pointer.yMm >= 0 && pointer.yMm <= TABLE_HEIGHT_MM;
  return inZone
    ? {
        depthMm: limitIntent('depthMm', Math.round(depthMm)),
        lateralMm: limitIntent('lateralMm', Math.round(pointer.yMm)),
      }
    : null;
}

/** Direction and power of a drag that starts on the disc, or null while it is too short to mean anything. */
export function aimTowards(
  pointer: Point,
  intent: LaunchIntent,
  side: Side,
): Partial<LaunchIntent> | null {
  const disc = launchPosition(intent, side);
  const forward = (pointer.xMm - disc.xMm) * (side === 'LEFT' ? 1 : -1);
  const down = pointer.yMm - disc.yMm;
  const length = Math.hypot(forward, down);
  if (length < DRAG_START_MM) {
    return null;
  }
  const angleDeg = (Math.atan2(down, forward) * 180) / Math.PI;
  return {
    angleDeg: limitIntent('angleDeg', Math.round(angleDeg * 10) / 10),
    powerPct: limitIntent('powerPct', Math.round(length * POWER_PCT_PER_MM * 10) / 10),
  };
}
