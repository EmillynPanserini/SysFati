import { defineConfig } from 'vitest/config'
import react from '@vitejs/plugin-react'
import { loadEnv } from 'vite'

export default defineConfig(({ mode }) => {
  const { SYSFATI_API_TARGET = 'http://127.0.0.1:8080' } = loadEnv(mode, process.cwd(), 'SYSFATI_')
  return {
    plugins: [react()],
    base: '/',
    build: { sourcemap: false, emptyOutDir: true, assetsInlineLimit: 0 },
    server: { host: '127.0.0.1', proxy: { '/api': SYSFATI_API_TARGET } },
    test: { environment: 'jsdom', include: ['src/tests/**/*.test.{ts,tsx}'] },
  }
})
