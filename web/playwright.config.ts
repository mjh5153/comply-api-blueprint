import { defineConfig, devices } from '@playwright/test';

// Runs against the built comply-web image (npm run e2e:image). The API and Google identity endpoints are mocked in
// each test with page.route; the container never needs network access.
const PORT = 8081;

export default defineConfig({
  testDir: './e2e',
  forbidOnly: !!process.env['CI'],
  retries: 0,
  workers: 1,
  reporter: process.env['CI'] ? [['list'], ['html', { open: 'never' }]] : 'list',
  use: { baseURL: `http://localhost:${PORT}`, trace: 'retain-on-failure' },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
  webServer: {
    command:
      `docker run --rm --name comply-web-e2e -p ${PORT}:8080` +
      ' -e COMPLY_API_ORIGIN=http://localhost:9' +
      ' -e COMPLY_FIREBASE_API_KEY=fake-api-key' +
      ' -e COMPLY_OPERATOR_TENANT_ID=operators-e2e' +
      ' comply-web:e2e',
    url: `http://localhost:${PORT}/config.json`,
    reuseExistingServer: false,
    timeout: 60_000,
    gracefulShutdown: { signal: 'SIGTERM', timeout: 10_000 },
  },
});
