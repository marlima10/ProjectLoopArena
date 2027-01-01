/** Table DS-M01, docs/REGRAS_JOGO.md. Origin at the top left corner of the playing area; y grows downwards. */
export const TABLE_WIDTH_MM = 2540;
export const TABLE_HEIGHT_MM = 1270;
export const FRAME_MM = 100;
export const RUBBER_MM = 30;
export const DISC_RADIUS_MM = 35;
export const LAUNCH_ZONE_MM = 250;
export const TARGET_OFFSET_MM = 700;
export const TARGET_RINGS = [
  { radiusMm: 400, points: 1 },
  { radiusMm: 300, points: 2 },
  { radiusMm: 200, points: 3 },
  { radiusMm: 80, points: 5 },
] as const;

/** Area shown by the canvas: the table, its frame and a small margin. */
const MARGIN_MM = 20;
export const VIEW_OFFSET_MM = FRAME_MM + MARGIN_MM;
export const VIEW_WIDTH_MM = TABLE_WIDTH_MM + 2 * VIEW_OFFSET_MM;
export const VIEW_HEIGHT_MM = TABLE_HEIGHT_MM + 2 * VIEW_OFFSET_MM;

export interface Point {
  readonly xMm: number;
  readonly yMm: number;
}

/** Converts a position on the screen into a position on the table. */
export function toTable(clientX: number, clientY: number, canvas: DOMRect): Point {
  return {
    xMm: ((clientX - canvas.left) / canvas.width) * VIEW_WIDTH_MM - VIEW_OFFSET_MM,
    yMm: ((clientY - canvas.top) / canvas.height) * VIEW_HEIGHT_MM - VIEW_OFFSET_MM,
  };
}
