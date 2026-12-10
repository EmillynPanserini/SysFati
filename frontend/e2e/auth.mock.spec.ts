import { expect, test } from '@playwright/test'
import { accessibility, evidence } from './visual'

test('login por teclado e reflow em quatro resoluções com sessão ausente simulada', async ({ page }) => {
  await page.route('**/api/v1/auth/me', route => route.fulfill({ status: 401, json: { code: 'AUTENTICACAO_NECESSARIA' } }))
  for (const [width, height] of [[1440, 900], [1280, 720], [768, 1024], [390, 844]] as const) {
    await page.setViewportSize({ width, height })
    await page.goto('/empresas')
    await expect(page.getByRole('heading', { name: 'Entre na sua conta' })).toBeVisible()
    await page.keyboard.press('Tab')
    await expect(page.getByLabel('E-mail')).toBeFocused()
    await page.keyboard.press('Tab')
    await expect(page.getByLabel('Senha', { exact: true })).toBeFocused()
    await page.keyboard.press('Tab')
    await page.keyboard.press('Space')
    await expect(page.getByLabel('Senha', { exact: true })).toHaveAttribute('type', 'text')
    await page.keyboard.press('Space')
    await accessibility(page)
    await evidence(page, `login-${width}x${height}`)
  }
})

test('falha de rede na consulta da sessão oferece recuperação', async ({ page }) => {
  await page.route('**/api/v1/auth/me', route => route.abort())
  await page.goto('/')
  await expect(page.getByRole('alert')).toContainText('Não foi possível conectar')
  await expect(page.getByRole('button', { name: 'Tentar novamente' })).toBeVisible()
  await expect(page.getByRole('img', { name: 'SysFati — Sistema Contábil' })).toBeVisible()
  await evidence(page, 'erro-conexao-mock')
})
