import { InjectionToken } from '@angular/core';
import { DISC_RADIUS_MM, LAUNCH_ZONE_MM, TABLE_HEIGHT_MM, TABLE_WIDTH_MM } from '../board/table';
import { Disc, Side } from './match-snapshot';

/** Length of the aiming line (ADR 017). Never a prediction: no bounces, contacts or final position. */
export const AIM_LINE_MM = new InjectionToken<number>('AIM_LINE_MM', { factory: () => 250 });

/** The launch being prepared. Distances are from the disc center, relative to the side of the player. */
export interface LaunchIntent {
  /** Distance from the edge behind the player. */
  readonly depthMm: number;
  /** Distance from the top edge of the table. */
  readonly lateralMm: number;
  /** Relative to the attack direction; positive points to the bottom of the table on both sides. */
  readonly angleDeg: number;
  readonly powerPct: number;
  readonly spinDegPerSec: number;
}

export interface Range {
  readonly min: number;
  readonly max: number;
}

/** Inclusive limits documented in docs/API_REST.md. The server checks them again. */
export const INTENT_LIMITS: Readonly<Record<keyof LaunchIntent, Range>> = {
  depthMm: { min: DISC_RADIUS_MM, max: LAUNCH_ZONE_MM - DISC_RADIUS_MM },
  lateralMm: { min: DISC_RADIUS_MM, max: TABLE_HEIGHT_MM - DISC_RADIUS_MM },
  angleDeg: { min: -88, max: 88 },
  powerPct: { min: 3, max: 100 },
  spinDegPerSec: { min: -360, max: 360 },
};

/** Same starting values for every turn (ADR 014); none of them is calculated from the target. */
export const NEUTRAL_INTENT: LaunchIntent = {
  depthMm: LAUNCH_ZONE_MM / 2,
  lateralMm: TABLE_HEIGHT_MM / 2,
  angleDeg: 0,
  powerPct: 70,
  spinDegPerSec: 0,
};

const CLEARANCE_MM = 0.5;

/** Keeps the value inside its limits, with the 3 decimal places the API accepts. */
export function limitIntent(field: keyof LaunchIntent, value: number): number {
  const { min, max } = INTENT_LIMITS[field];
  return Math.round(Math.min(max, Math.max(min, value)) * 1000) / 1000;
}

export function launchPosition(intent: LaunchIntent, side: Side): { xMm: number; yMm: number } {
  const xMm = side === 'LEFT' ? intent.depthMm : TABLE_WIDTH_MM - intent.depthMm;
  return { xMm: Math.round(xMm * 1000) / 1000, yMm: intent.lateralMm };
}

/** Only a warning for the player: the server decides whether the position is free. */
export function looksOccupied(intent: LaunchIntent, side: Side, discs: readonly Disc[]): boolean {
  const { xMm, yMm } = launchPosition(intent, side);
  const required = 2 * DISC_RADIUS_MM + CLEARANCE_MM;
  return discs.some((disc) => Math.hypot(disc.xMm - xMm, disc.yMm - yMm) < required);
}
