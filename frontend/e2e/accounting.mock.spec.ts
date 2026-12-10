import { expect, test, type Page } from '@playwright/test'
import { accessibility, evidence } from './visual'

const entry = { id: 'id', empresaId: 'empresa', exercicioId: 'ano', periodoId: 'mes', data: '2025-09-02',
  numero: null, origem: 'MANUAL', status: 'RASCUNHO', historico: 'Escrituração de teste', estornoDeId: null }
const account = { id: 'caixa', codigo: '1.1.01.001', descricao: 'Caixa Geral', ativa: true, tipo: 'ANALITICA', contaPaiId: null }
const synthetic = { ...account, id: 'sintetica', codigo: '1.1', descricao: 'Grupo sintético', tipo: 'SINTETICA' }
const page_ = (itens: object[]) => ({ pagina: 0, tamanho: 100, temProxima: false, itens })

async function simulate(browser: Page, archived = false) {
  const lines: object[] = [
    { id: 'p1', contaId: 'caixa', tipo: 'DEBITO', valor: '10.00', historico: null },
    { id: 'p2', contaId: 'caixa', tipo: 'CREDITO', valor: '10.00', historico: null },
  ]
  let pendingLine: object | undefined
  const requests: string[] = []
  await browser.route('**/api/v1/**', async route => {
    const request = route.request()
    const url = new URL(request.url())
    const path = url.pathname.slice('/api/v1'.length)
    requests.push(request.method() + ' ' + path + url.search)
    if (path === '/auth/me') return route.fulfill({ json: { usuarioId: 'user', nome: 'Aluna', email: 'a@example.test' } })
    if (path === '/auth/csrf') return route.fulfill({ json: { token: 'teste', headerName: 'X-CSRF-TOKEN' } })
    if (path === '/empresas') return route.fulfill({ json: page_([{ id: 'empresa', razaoSocial: 'Empresa fictícia', ativa: !archived }]) })
    if (path.endsWith('/exercicios')) return route.fulfill({ json: page_([{ id: 'ano', ano: 2025, inicio: '2025-01-01', fim: '2025-12-31', status: 'ABERTO' }]) })
    if (path.endsWith('/periodos')) return route.fulfill({ json: [{ id: 'mes', ano: 2025, mes: 9, inicio: '2025-09-01', fim: '2025-09-30', status: 'ABERTO' }] })
    if (path.endsWith('/plano-contas')) return route.fulfill({ json: { contas: [account, synthetic] } })
    if (path.endsWith('/lancamentos/id')) return route.fulfill({ json: { lancamento: entry, partidas: lines } })
    if (path.endsWith('/partidas') && request.method() === 'POST') {
      pendingLine = { ...request.postDataJSON(), id: 'p3' }
      return route.abort()
    }
    if (path.endsWith('/diario')) return route.fulfill({ json: { lancamentos: [], totalDebitos: '0.00', totalCreditos: '0.00' } })
    if (path.endsWith('/diario/pdf')) return route.fulfill({ contentType: 'application/pdf', body: '%PDF-1.7\n%%EOF' })
    return route.fulfill({ status: 404 })
  })
  return { requests, settle: () => { if (pendingLine) lines.push(pendingLine) } }
}

test('refaz a consulta após resposta perdida e preserva a partida salva sem replay', async ({ page }) => {
  const { requests, settle } = await simulate(page)
  await page.goto('/lancamentos/empresa/id')
  const confirm = page.getByRole('button', { name: 'Confirmar lançamento' })
  await expect(confirm).toBeEnabled()
  const search = page.getByLabel('Buscar conta por código ou nome')
  await search.fill('Caixa')
  await search.press('Tab')
  await expect(page.getByLabel('Conta contábil')).toBeFocused()
  await expect(page.getByLabel('Conta contábil').locator('option')).toHaveCount(2)
  await page.getByLabel('Conta contábil').selectOption('caixa')
  await page.getByLabel('Valor', { exact: true }).fill('30,25')
  await expect(confirm).toBeDisabled()
  const save = page.getByRole('button', { name: 'Salvar partida' })
  await save.click()
  await expect(page.getByText(/ainda pode estar processando/)).toBeVisible()
  await expect(save).toBeDisabled()
  await expect(confirm).toBeDisabled()
  await expect(page.getByRole('region', { name: 'Partidas do lançamento' })).not.toContainText('30,25')
  settle()
  await page.getByRole('button', { name: 'Atualizar consulta' }).click()
  await expect(save).toBeEnabled()
  await expect(page.getByRole('region', { name: 'Partidas do lançamento' })).toContainText('30,25')
  expect(requests.filter(path => path.startsWith('POST ') && path.endsWith('/partidas'))).toHaveLength(1)
  await expect(page.getByRole('button', { name: 'Confirmar lançamento' })).toBeDisabled()
})

test('empresa arquivada conserva consulta e exporta o recorte efetivamente emitido', async ({ page }) => {
  const { requests } = await simulate(page, true)
  await page.goto('/lancamentos/empresa/id')
  await expect(page.getByText('Empresa arquivada. O lançamento está disponível para consulta.')).toBeVisible()
  await expect(page.getByRole('button', { name: 'Cancelar rascunho' })).toHaveCount(0)
  await page.locator('summary').filter({ hasText: 'Livros Contábeis' }).click()
  await page.getByRole('link', { name: 'Livro Diário', exact: true }).click()
  await expect(page.getByRole('button', { name: 'Consultar relatório' })).toHaveCount(0)
  await expect(page.getByText('Nenhum lançamento escriturado no recorte')).toBeVisible()
  await page.getByLabel('Data inicial').fill('2025-09-05')
  const downloaded = page.waitForEvent('download')
  await page.getByRole('button', { name: 'Baixar PDF' }).click()
  await downloaded
  expect(requests.some(path => path.endsWith('/diario/pdf?inicio=2025-09-05&fim=2025-09-30'))).toBe(true)
})

test('Diário em 390 px mantém tabela única sem rolagem lateral e sem ocultar dados essenciais', async ({ page }) => {
  const partida = (id: string, tipo: string, codigoConta: string, nomeConta: string, valor: string) =>
    ({ id, tipo, contaId: id, codigoConta, nomeConta, valor, historico: null })
  const lancamento = (numero: number, historico: string, partidas: object[], total: string) => ({
    referencia: { id: `l${numero}`, numero }, data: '2025-09-02', historico, origem: 'MANUAL', status: 'CONFIRMADO',
    original: null, partidas, totalDebitos: total, totalCreditos: total,
  })
  await page.route('**/api/v1/**', route => {
    const path = new URL(route.request().url()).pathname.slice('/api/v1'.length)
    if (path === '/auth/me') return route.fulfill({ json: { usuarioId: 'user', nome: 'Aluna', email: 'a@example.test' } })
    if (path === '/auth/csrf') return route.fulfill({ json: { token: 'teste', headerName: 'X-CSRF-TOKEN' } })
    if (path === '/empresas') return route.fulfill({ json: page_([{ id: 'empresa', razaoSocial: 'Empresa fictícia', ativa: true }]) })
    if (path.endsWith('/exercicios')) return route.fulfill({ json: page_([{ id: 'ano', ano: 2025, inicio: '2025-01-01', fim: '2025-12-31', status: 'ABERTO' }]) })
    if (path.endsWith('/periodos')) return route.fulfill({ json: [{ id: 'mes', ano: 2025, mes: 9, inicio: '2025-09-01', fim: '2025-09-30', status: 'ABERTO' }] })
    if (path.endsWith('/diario')) return route.fulfill({ json: { totalDebitos: '1364.00', totalCreditos: '1364.00', lancamentos: [
      lancamento(1, 'Integralização de capital', [partida('a', 'DEBITO', '1.1.01.001', 'Caixa Geral', '1000.00'),
        partida('b', 'CREDITO', '3.1.001', 'Capital Social Subscrito', '1000.00')], '1000.00'),
      lancamento(2, 'Venda de mercadorias com custo', [partida('c', 'DEBITO', '1.1.01.001', 'Caixa Geral', '240.00'),
        partida('d', 'DEBITO', '4.1.001', 'Custo das Mercadorias Vendidas', '124.00'),
        partida('e', 'CREDITO', '3.3.001', 'Receita de Vendas', '240.00'),
        partida('f', 'CREDITO', '1.1.03.001', 'Mercadorias para Revenda', '124.00')], '364.00'),
    ] } })
    return route.fulfill({ status: 404 })
  })
  for (const width of [1366, 390]) {
    await page.setViewportSize({ width, height: 900 })
    await page.goto('/relatorios?tipo=diario')
    const diario = page.getByRole('region', { name: 'Livro Diário' })
    await expect(diario.getByRole('row')).toHaveCount(3)
    const linha = diario.getByRole('row', { name: /Integralização de capital/ })
    // Dados essenciais visíveis em qualquer largura: referência, data, histórico, débito, crédito, valor e ação.
    for (const texto of ['02/09/2025', '1.1.01.001 · Caixa Geral', '3.1.001 · Capital Social Subscrito', 'R$ 1.000,00']) {
      await expect(linha.getByText(texto, { exact: true }).filter({ visible: true })).toHaveCount(1)
    }
    await expect(diario.getByRole('row', { name: /Venda de mercadorias/ }).getByText('Múltiplas contas (2)').filter({ visible: true })).toHaveCount(2)
    await linha.scrollIntoViewIfNeeded()
    await expect(linha.getByRole('button', { name: 'Exibir 1' })).toBeInViewport({ ratio: 1 })
    const rolagem = await diario.evaluate(frame => frame.scrollWidth - frame.clientWidth)
    expect(rolagem, `rolagem lateral em ${width}px`).toBeLessThanOrEqual(0)
    await expect(page.getByText('Deslize a tabela ou use as setas para ver mais colunas.')).toHaveCount(0)
    await accessibility(page)
    await evidence(page, `diario-${width}`, 'sysfati-f7')
  }
})
