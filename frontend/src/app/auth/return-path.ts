import { Injectable } from '@angular/core';

const KEY = 'loop-arena.return-path';

/** Keeps the page the player wanted while the browser goes to the login page, which always returns to "/". */
@Injectable({ providedIn: 'root' })
export class ReturnPath {
  save(path: string): void {
    sessionStorage.setItem(KEY, path);
  }

  /** Reads and forgets, because the path may carry a room invite. */
  take(): string | null {
    const path = sessionStorage.getItem(KEY);
    sessionStorage.removeItem(KEY);
    return path;
  }
}
