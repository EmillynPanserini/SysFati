import { expect, test } from '@playwright/test'
import { evidence } from './visual'

test('escrita de estoque incerta mantém o bloqueio ao fechar ou alternar formulários', async ({ page }) => {
  let writes = 0
  let sales = 0
  let reads = 0
  let persisted = false
  const product = { id: 'prod', codigo: 'UN-01', descricao: 'Produto de teste', unidade: 'UN', ativo: true }
  await page.route('**/api/v1/**', route => {
    const path = new URL(route.request().url()).pathname
    if (path.endsWith('/auth/me')) return route.fulfill({ json: { usuarioId: 'user', nome: 'Aluna', email: 'a@example.test' } })
    if (path.endsWith('/auth/csrf')) return route.fulfill({ json: { token: 'teste', headerName: 'X-CSRF-TOKEN' } })
    if (path.endsWith('/empresas')) return route.fulfill({ json: { itens: [{ id: 'empresa', razaoSocial: 'Empresa fictícia', ativa: true }], temProxima: false } })
    if (path.endsWith('/exercicios')) return route.fulfill({ json: { itens: [{ id: 'ano', ano: 2025, inicio: '2025-01-01', fim: '2025-12-31', status: 'ABERTO' }], temProxima: false } })
    if (path.endsWith('/periodos')) return route.fulfill({ json: [{ id: 'mes', ano: 2025, mes: 9, inicio: '2025-09-01', fim: '2025-09-30', status: 'ABERTO' }] })
    if (path.endsWith('/plano-contas')) return route.fulfill({ json: { contas: [{ id: 'caixa', codigo: '1.1.01.001', descricao: 'Caixa Geral', ativa: true, tipo: 'ANALITICA' }] } })
    if (path.endsWith('/estoque/produtos/prod')) {
      reads++
      return route.fulfill({ json: { produto: product, saldo: { quantidade: persisted ? '1.125000' : '0', valor: persisted ? '1.27' : '0.00' }, movimentos: [], reversoes: [] } })
    }
    if (path.endsWith('/estoque/compras')) {
      writes++
      expect(route.request().postDataJSON()).toMatchObject({ produtoId: 'prod', quantidade: '1.125000', valorUnitario: '1.12345678' })
      return route.abort()
    }
    if (path.endsWith('/estoque/vendas')) {
      sales++
      return route.fulfill({ status: 429, headers: { 'Retry-After': '60' } })
    }
    return route.fulfill({ status: 404 })
  })
  await page.goto('/estoque/produtos/prod')
  await page.getByRole('button', { name: 'Registrar compra' }).click()
  await page.getByLabel('Quantidade', { exact: true }).fill('1,125000')
  await page.getByLabel('Custo unitário', { exact: true }).fill('1,12345678')
  await page.getByLabel('Contrapartida', { exact: true }).selectOption('caixa')
  await page.getByLabel('Histórico', { exact: true }).fill('Compra fictícia')
  await page.getByRole('button', { name: 'Compra de mercadorias', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: /^Confirmar/ }).click()
  await expect(page.getByText(/pode ainda estar em processamento/)).toBeVisible()
  await expect(page.getByRole('button', { name: 'Compra de mercadorias', exact: true })).toHaveCount(0)
  await expect.poll(() => reads).toBeGreaterThanOrEqual(2)
  await expect(page.getByText('0 UN', { exact: true })).toBeVisible()
  persisted = true
  await page.getByRole('button', { name: 'Atualizar consultas' }).click()
  await expect(page.getByText('1,125000 UN')).toBeVisible()
  await page.getByRole('button', { name: 'Voltar à ficha' }).click()
  const purchase = page.getByRole('button', { name: 'Registrar compra' })
  await expect(purchase).toBeFocused()
  await expect(page.getByText(/pode ainda estar em processamento/)).toHaveCount(0)
  await page.getByRole('button', { name: 'Registrar venda' }).click()
  await expect(page.getByRole('button', { name: 'Venda de mercadorias', exact: true })).toBeVisible()
  await page.getByLabel('Quantidade', { exact: true }).fill('1')
  await page.getByLabel('Preço unitário', { exact: true }).fill('2,50')
  await page.getByLabel('Contrapartida', { exact: true }).selectOption('caixa')
  await page.getByLabel('Histórico', { exact: true }).fill('Venda fictícia')
  await page.getByRole('button', { name: 'Venda de mercadorias', exact: true }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('button', { name: /^Confirmar/ }).click()
  await expect(dialog.getByRole('alert')).toContainText('Limite de solicitações')
  await page.keyboard.press('Escape')
  await expect(dialog).toHaveCount(0)
  await page.getByRole('button', { name: 'Voltar à ficha' }).click()
  await page.getByRole('button', { name: 'Registrar venda' }).click()
  await expect(page.getByRole('button', { name: 'Venda de mercadorias', exact: true })).toBeDisabled()
  await page.getByRole('button', { name: 'Registrar compra' }).click()
  await expect(page.getByText(/pode ainda estar em processamento/)).toBeVisible()
  await expect(page.getByRole('button', { name: 'Compra de mercadorias', exact: true })).toHaveCount(0)
  expect(writes).toBe(1)
  expect(sales).toBe(1)
  await evidence(page, 'compra-resposta-incerta', '13d')
})

test('auditoria pagina e expande um evento de entidade excluída', async ({ page }) => {
  const calls: URL[] = []
  await page.route('**/api/v1/**', route => {
    const url = new URL(route.request().url())
    if (url.pathname.endsWith('/auth/me')) return route.fulfill({ json: { usuarioId: 'u', nome: 'Usuária', email: 'a@example.test' } })
    if (url.pathname.endsWith('/empresas')) return route.fulfill({ json: { itens: [], temProxima: false } })
    if (url.pathname.endsWith('/auditoria/pessoal')) {
      calls.push(url)
      const next = url.searchParams.get('pagina') === '1'
      return route.fulfill({ json: { pagina: next ? 1 : 0, temProxima: !next, eventos: [{
        id: next ? 'e2' : 'e1', ocorridoEm: '2025-09-01T10:00:00Z', acao: 'CANCELAR_RASCUNHO_MANUAL',
        entidade: 'LANCAMENTO_CONTABIL', entidadeId: next ? 'id-excluido-2' : 'id-excluido-1', usuarioId: 'u', empresaId: null,
        anteriores: { campos: { status: 'RASCUNHO' }, competencias: [], partidas: [{ valor: '90.00' }] }, novos: null,
      }] } })
    }
    return route.fulfill({ status: 404 })
  })
  await page.goto('/auditoria/pessoal')
  await expect(page.getByText('id-excluido-1')).toBeVisible()
  await page.getByText('Ver detalhes', { exact: true }).click()
  await expect(page.getByText('90.00')).toBeVisible()
  await page.getByRole('button', { name: 'Próxima' }).click()
  await expect(page.getByText('id-excluido-2')).toBeVisible()
  expect([...new Set(calls.map(url => url.searchParams.get('pagina')))]).toEqual(['0', '1'])
  await page.getByLabel('Código da ação').fill('ACAO_FUTURA')
  await page.getByLabel('Código da entidade').fill('LANCAMENTO_CONTABIL')
  await page.getByRole('button', { name: 'Aplicar filtros' }).click()
  await expect.poll(() => calls.at(-1)?.searchParams.get('acao')).toBe('ACAO_FUTURA')
  expect(calls.at(-1)?.searchParams.get('entidade')).toBe('LANCAMENTO_CONTABIL')
})
