import { defineConfig } from '@playwright/test'

const port = process.env.E2E_BACKEND_URL ? 5188 : 5187
const baseURL = `http://127.0.0.1:${port}`

export default defineConfig({
  outputDir: process.env.E2E_BACKEND_URL
    ? 'test-results/backend'
    : 'test-results/workspace',
  testDir: './e2e',
  timeout: 30_000,
  use: {
    baseURL,
    headless: true,
  },
  webServer: {
    command: `npm run dev -- --host 127.0.0.1 --port ${port}`,
    url: baseURL,
    reuseExistingServer: false,
    timeout: 30_000,
  },
})
