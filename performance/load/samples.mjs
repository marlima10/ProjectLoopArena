import { createWriteStream } from 'node:fs';
import { finished } from 'node:stream/promises';

/** One JSON object per line. `at` is the wall clock in ms, which the server shares. */
export class Samples {
  constructor(path) {
    this.stream = createWriteStream(path);
  }

  add(kind, fields) {
    this.stream.write(`${JSON.stringify({ kind, at: Date.now(), ...fields })}\n`);
  }

  async close() {
    this.stream.end();
    await finished(this.stream);
  }
}
