import { defineConfig, devices } from '@playwright/test';
import { WORKERS } from './support/identities';

// The page content saved after a failure would show invites and the login form.
process.env['PLAYWRIGHT_NO_COPY_PROMPT'] = '1';

export default defineConfig({
  testMatch: '**/*.e2e.ts',
  outputDir: './results',
  globalSetup: './support/environment.ts',
  // Includes creating the images the first time.
  globalTimeout: 20 * 60_000,
  timeout: 90_000,
  expect: { timeout: 15_000 },
  fullyParallel: true,
  workers: WORKERS,
  // A failure must be explained, not hidden by another attempt.
  retries: 0,
  forbidOnly: !!process.env['CI'],
  // Only text: an HTML report or a trace would store passwords, cookies and invites.
  reporter: 'list',
  use: {
    ...devices['Desktop Chrome'],
    locale: 'pt-BR',
    actionTimeout: 15_000,
    trace: 'off',
    video: 'off',
    screenshot: 'off',
  },
});
