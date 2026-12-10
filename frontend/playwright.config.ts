import { defineConfig, devices } from '@playwright/test'

const live = process.env.SYSFATI_E2E_LIVE === '1'
const packaged = process.env.SYSFATI_E2E_PACKAGED === '1'
// Testes reais só contra backend isolado (JAR sobre banco de testes); nunca contra sysfati_local.
if (live && process.env.SYSFATI_API_TARGET !== 'http://127.0.0.1:18073') {
  throw new Error('Os testes reais exigem um backend isolado em http://127.0.0.1:18073.')
}

export default defineConfig({
  testDir: './e2e',
  testMatch: live ? '**/*.live.spec.ts' : '**/*.mock.spec.ts',
  workers: 1,
  use: {
    ...devices['Desktop Chrome'],
    channel: process.env.SYSFATI_BROWSER_CHANNEL || undefined,
    baseURL: packaged ? 'http://127.0.0.1:18073' : 'http://127.0.0.1:4173',
    screenshot: 'only-on-failure',
  },
  webServer: packaged ? undefined : {
    command: 'npm run dev -- --port 4173 --strictPort --bypass-lock',
    url: 'http://127.0.0.1:4173',
    reuseExistingServer: false,
  },
})
