/** jsdom has no canvas: records the calls so the tests can check what was painted. */
export interface CanvasCall {
  readonly name: string;
  readonly args: readonly unknown[];
  readonly strokeStyle: unknown;
}

export function recordingContext(): { ctx: CanvasRenderingContext2D; calls: CanvasCall[] } {
  const calls: CanvasCall[] = [];
  const state: Record<string, unknown> = {};
  const gradient = { addColorStop: () => undefined };
  const ctx = new Proxy(state, {
    get: (target, name: string) =>
      name in target
        ? target[name]
        : (...args: unknown[]) => {
            calls.push({ name, args, strokeStyle: target['strokeStyle'] });
            return gradient;
          },
  });
  return { ctx: ctx as unknown as CanvasRenderingContext2D, calls };
}

export class FakeResizeObserver {
  observe(): void {
    // The tests paint when the scene changes.
  }

  disconnect(): void {
    // Nothing to release.
  }
}
