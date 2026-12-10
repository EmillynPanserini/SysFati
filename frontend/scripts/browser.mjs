import { spawnSync } from 'node:child_process'
import { realpathSync } from 'node:fs'
import { createRequire } from 'node:module'

const require = createRequire(import.meta.url)
const result = spawnSync(process.execPath, [
  realpathSync.native(require.resolve('@playwright/test/cli')), 'test', ...process.argv.slice(2),
], { cwd: realpathSync.native(process.cwd()), stdio: 'inherit' })
if (result.error) throw result.error
process.exitCode = result.status ?? 1
