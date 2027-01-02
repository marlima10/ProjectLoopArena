import { AssertionError } from 'node:assert/strict';
import { test } from 'node:test';

/** A failure whose message was written by these tests, without anything received from a service. */
export class CheckError extends Error {}

function safeMessage(error) {
  const written = error instanceof CheckError || (error instanceof AssertionError && !error.generatedMessage);
  return written ? error.message : `Erro inesperado: ${error?.name}`;
}

/** Like test(), but a failure only shows a fixed message and the line: pages, codes and links hold credentials. */
export function check(name, run) {
  test(name, async () => {
    try {
      await run();
    } catch (error) {
      const lines = String(error?.stack).match(/^\s+at .*file:\/\/\/tests\/[\w.-]+:\d+:\d+\)?$/gm) ?? [];
      const failure = new Error(safeMessage(error));
      failure.stack = [failure.message, ...lines].join('\n');
      throw failure;
    }
  });
}
