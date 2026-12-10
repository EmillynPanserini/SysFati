import { expect, test } from '@playwright/test'
import { accessibility, evidence } from './visual'

for (const scenario of ['none', 'before', 'after', 'validation', 'validation-390'] as const) {
  test(`modal atômico permite recuperação segura: ${scenario}`, async ({ page }) => {
    const failure = scenario === 'validation-390' ? 'validation' : scenario
    if (scenario === 'validation-390') await page.setViewportSize({ width: 390, height: 844 })
    const writes: string[] = []
    const entry = { id: 'e1', empresaId: 'c1', exercicioId: 'y1', periodoId: 'p1', status: 'CONFIRMADO', numero: '1', data: '2025-01-01' }
    await page.route('**/api/v1/**', route => {
      const request = route.request()
      const path = new URL(request.url()).pathname
      if (path.endsWith('/auth/me')) return route.fulfill({ json: { usuarioId: 'u1', nome: 'Teste' } })
      if (path.endsWith('/auth/csrf')) return route.fulfill({ json: { token: 'test', headerName: 'X-CSRF-TOKEN' } })
      if (request.method() === 'POST') {
        writes.push(path)
        expect(path).toContain('/operacoes-lancamento/')
        expect(request.postDataJSON().partidas).toHaveLength(failure === 'none' ? 3 : 2)
        if (failure === 'validation') return route.fulfill({ status: 422, contentType: 'application/problem+json', json: { detail: 'Competência fechada.' } })
        if (failure !== 'none' && writes.length === 1) return route.abort()
        return route.fulfill({ json: entry })
      }
      if (path.includes('/operacoes-lancamento/')) return failure === 'after' ? route.fulfill({ json: entry }) : route.fulfill({ status: 404 })
      if (path.endsWith('/saldos-iniciais')) return route.fulfill({ json: { permitida: true, motivo: '' } })
      if (path.endsWith('/empresas')) return route.fulfill({ json: { itens: [{ id: 'c1', razaoSocial: 'Empresa Teste', ativa: true }], temProxima: false } })
      if (path.endsWith('/exercicios')) return route.fulfill({ json: { itens: [{ id: 'y1', ano: 2025, inicio: '2025-01-01', fim: '2025-12-31', status: 'ABERTO' }], temProxima: false } })
      if (path.endsWith('/periodos')) return route.fulfill({ json: [{ id: 'p1', ano: 2025, mes: 1, inicio: '2025-01-01', fim: '2025-01-31', status: 'ABERTO' }] })
      if (path.endsWith('/plano-contas')) return route.fulfill({ json: { contas: [
        { id: 'a1', codigo: '1', descricao: 'Caixa', ativa: true, tipo: 'ANALITICA' },
        { id: 'a2', codigo: '2', descricao: 'Capital', ativa: true, tipo: 'ANALITICA' },
      ] } })
      return route.fulfill({ status: 404 })
    })
    await page.goto('/')
    await expect(page.locator('.header-company')).toHaveText('Empresa Teste')
    if (scenario === 'validation-390') await page.getByRole('button', { name: 'Abrir navegação' }).click()
    await page.getByRole('button', { name: 'Novo Lançamento', exact: true }).click()
    const dialog = page.getByRole('dialog', { name: 'Novo Lançamento' })
    await dialog.getByLabel('Histórico', { exact: true }).fill('Integralização')
    await dialog.getByLabel('Conta a debitar', { exact: true }).selectOption('a1')
    await dialog.getByLabel('Conta a creditar', { exact: true }).selectOption('a2')
    await dialog.getByLabel('Valor (R$)').fill('123,45')
    if (failure === 'none') {
      await dialog.getByRole('button', { name: 'Lançamento composto', exact: true }).click()
      await dialog.getByLabel('Conta da partida 1', { exact: true }).selectOption('a1')
      await dialog.getByLabel('Valor da partida 1 (R$)', { exact: true }).fill('100,00')
      await dialog.getByLabel('Conta da partida 2', { exact: true }).selectOption('a2')
      await dialog.getByLabel('Valor da partida 2 (R$)', { exact: true }).fill('123,45')
      await expect(dialog.getByRole('button', { name: 'Confirmar lançamento' })).toBeDisabled()
      await dialog.getByRole('button', { name: 'Adicionar partida' }).click()
      await dialog.getByLabel('Conta da partida 3', { exact: true }).selectOption('a1')
      await dialog.getByLabel('Natureza da partida 3', { exact: true }).selectOption('DEBITO')
      await dialog.getByLabel('Valor da partida 3 (R$)', { exact: true }).fill('23,45')
      await expect(dialog.getByRole('button', { name: 'Confirmar lançamento' })).toBeEnabled()
      await dialog.getByRole('button', { name: 'Adicionar partida' }).click()
      await expect(dialog.getByRole('button', { name: 'Confirmar lançamento' })).toBeDisabled()
      await dialog.getByRole('button', { name: 'Remover partida 4' }).click()
      await expect(dialog.getByRole('button', { name: 'Confirmar lançamento' })).toBeEnabled()
    }
    await accessibility(page)
    await dialog.getByRole('button', { name: 'Confirmar lançamento' }).click()
    if (failure === 'none') {
      await expect(dialog).toHaveCount(0)
      await expect(page).toHaveURL(/tipo=diario/)
      expect(writes).toHaveLength(1)
    } else if (failure === 'validation') {
      await expect(dialog).toContainText('Competência fechada.')
      await expect(dialog.getByRole('alert').filter({ hasText: 'Competência fechada.' })).toBeInViewport({ ratio: 1 })
      await evidence(page, `modal-erro-${scenario}`, 'sysfati-f1')
      page.on('dialog', d => d.accept())
      await dialog.getByRole('button', { name: 'Cancelar', exact: true }).click()
      await expect(dialog).toHaveCount(0)
    } else {
      await expect(dialog).toContainText('Resultado a conferir.')
      // F4: texto amigável e data brasileira; o identificador técnico segue só no atributo e na requisição.
      await expect(dialog).toContainText('01/01/2025 · Integralização')
      await expect(dialog).not.toContainText(/[0-9a-f]{8}-[0-9a-f]{4}-|\d{4}-\d{2}-\d{2}/)
      const operacao = await dialog.locator('[data-operacao]').getAttribute('data-operacao')
      expect(writes[0]).toContain(`/operacoes-lancamento/${operacao}`)
      await evidence(page, `modal-resultado-a-conferir-${scenario}`, 'sysfati-f4')
      await dialog.getByRole('button', { name: 'Fechar e conferir depois' }).click()
      await page.getByRole('button', { name: 'Novo Lançamento', exact: true }).click()
      await expect(dialog).toContainText('Resultado a conferir.')
      await dialog.getByRole('button', { name: failure === 'after' ? 'Consultar resultado' : 'Reenviar a mesma operação' }).click()
      await expect(dialog).toHaveCount(0)
      expect(writes).toHaveLength(failure === 'after' ? 1 : 2)
      if (failure === 'before') expect(writes[0]).toBe(writes[1])
    }
    expect(writes.filter(path => path.endsWith('/lancamentos'))).toHaveLength(0)
  })
}

test('cabeçalho SysFati mantém menus por teclado e empresa em telas estreitas', async ({ page }) => {
  await page.route('**/api/v1/**', route => {
    const url = route.request().url()
    if (url.endsWith('/auth/me')) return route.fulfill({ json: { usuarioId: 'u1', nome: 'Pessoa Teste', email: 'teste@example.test' } })
    return route.fulfill({ json: { itens: [], pagina: 0, tamanho: 100, temProxima: false } })
  })
  for (const width of [1440, 768, 390]) {
    await page.setViewportSize({ width, height: 900 })
    await page.goto('/')
    await expect(page.getByRole('heading', { name: 'Visão geral' })).toBeVisible()
    if (width <= 1100) await page.getByRole('button', { name: 'Abrir navegação' }).click()
    const summary = page.locator('summary').filter({ hasText: 'Livros Contábeis' })
    await summary.focus()
    await page.keyboard.press('Enter')
    await expect(page.getByRole('link', { name: 'Livro Razão', exact: true })).toBeVisible()
    await page.keyboard.press('Escape')
    await expect(summary).toBeFocused()
    await expect(page.getByRole('link', { name: 'Livro Razão', exact: true })).not.toBeVisible()
    await expect(page.locator('aside.sidebar')).toHaveCount(0)
    await expect(page.locator('.header-company')).toContainText('Selecione uma empresa')
    await accessibility(page)
    await evidence(page, `cabecalho-${width}`, 'sysfati-s1')
  }
})
