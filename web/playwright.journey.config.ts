import { defineConfig, devices } from '@playwright/test';

// The review journey against the real API (npm run e2e:journey). Start the API first, from the repository root:
//   ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am -Pcomply-journey test-compile -DskipTests
// It serves the API on 127.0.0.1:8092 and seeds on 127.0.0.1:8093 (ReviewJourneyServer). Google sign-in is mocked in
// each test; the API is not.
const PORT = 8082;

export default defineConfig({
  testDir: './e2e-journey',
  forbidOnly: !!process.env['CI'],
  retries: 0,
  workers: 1,
  timeout: 60_000,
  reporter: process.env['CI'] ? [['list'], ['html', { open: 'never', outputFolder: 'playwright-report-journey' }]] : 'list',
  outputDir: 'test-results-journey',
  use: { baseURL: `http://localhost:${PORT}`, trace: 'retain-on-failure' },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
  webServer: [
    {
      // Only checks the API is up; it is started outside Playwright because Maven owns its classpath.
      command: 'node -e "process.exit(1)"',
      url: 'http://127.0.0.1:8093/health',
      reuseExistingServer: true,
      timeout: 5_000,
    },
    {
      command:
        `docker run --rm --name comply-web-journey -p 127.0.0.1:${PORT}:8080` +
        ' -e COMPLY_API_ORIGIN=http://localhost:8092' +
        ' -e COMPLY_FIREBASE_API_KEY=fake-api-key' +
        ' -e COMPLY_OPERATOR_TENANT_ID=operators-e2e' +
        ' comply-web:e2e',
      url: `http://localhost:${PORT}/config.json`,
      reuseExistingServer: false,
      timeout: 60_000,
      gracefulShutdown: { signal: 'SIGTERM', timeout: 10_000 },
    },
  ],
});
