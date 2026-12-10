import { randomUUID } from 'node:crypto'
import { mkdir, readFile, writeFile } from 'node:fs/promises'
import { expect, test, type Page } from '@playwright/test'
import { accessibility, evidence } from './visual'

async function capture(page: Page, name: string) {
  await page.evaluate(() => window.scrollTo(0, 0))
  await evidence(page, name, 'sysfati-hom')
  if (process.env.SYSFATI_E2E_PACKAGED === '1') await page.screenshot({ path: `.validation/evidencias/sysfati-hom/${name}.png`, fullPage: !['abertura', 'plano', 'modal'].some(prefix => name.startsWith(prefix)) })
}

async function responsive(page: Page, name: string) {
  for (const viewport of [{ width: 1366, height: 768 }, { width: 390, height: 844 }]) {
    await page.setViewportSize(viewport)
    await accessibility(page)
    await capture(page, `${name}-${viewport.width}`)
  }
  await page.setViewportSize({ width: 1366, height: 768 })
}

async function menu(page: Page, group: string, link: string) {
  await page.locator('summary').filter({ hasText: group }).click()
  await page.getByRole('navigation', { name: 'Navegação principal' }).getByRole('link', { name: link, exact: true }).click()
}

async function operation(page: Page, label: string) {
  await page.getByRole('button', { name: label, exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: /^Confirmar/ }).click()
}

test('SysFati integrado: modal, plano Excel, PEPS, seis relatórios e isolamento', async ({ page }) => {
  test.setTimeout(240_000)
  page.setDefaultTimeout(15_000)
  const errors: string[] = []
  page.on('pageerror', error => errors.push(error.message))
  await page.setViewportSize({ width: 1366, height: 768 })
  await page.goto('/cadastro')
  await responsive(page, 'cadastro-usuario')
  await page.getByLabel('Nome', { exact: true }).fill('Validação SysFati')
  const email = `sysfati-${randomUUID()}@example.test`
  await page.getByLabel('E-mail').fill(email)
  const senha = 'Senha de teste isolado SysFati'
  await page.getByLabel('Senha', { exact: true }).fill(senha)
  await page.getByRole('button', { name: 'Criar conta' }).click()
  await expect(page.getByText(/Conta criada/)).toBeVisible()
  await responsive(page, 'login')
  await page.getByLabel('Senha', { exact: true }).fill(senha)
  await page.getByRole('button', { name: 'Entrar', exact: true }).click()
  await responsive(page, 'visao-geral')
  await page.getByRole('link', { name: 'Cadastrar empresa', exact: true }).click()
  await responsive(page, 'cadastro-empresa')
  await page.getByLabel('Razão social').fill('SysFati Comércio Teste')
  await page.locator('input[type=month]').fill('2027-01')
  await page.getByRole('button', { name: 'Cadastrar empresa' }).click()
  await expect(page.getByLabel('Competência', { exact: true })).toBeEnabled()
  const company = await page.getByLabel('Empresa', { exact: true }).inputValue()
  const year = await page.getByLabel('Exercício', { exact: true }).inputValue()
  const base = `/api/v1/empresas/${company}`
  const reportBase = `${base}/exercicios/${year}/relatorios`
  const plan = await (await page.request.get(base + '/plano-contas')).json() as { contas: { id: string; codigo: string }[] }
  const account = (codigo: string) => plan.contas.find(c => c.codigo === codigo)!.id

  await menu(page, 'Cadastros', 'Balancete Inicial')
  await expect(page.getByRole('region', { name: 'Balancete Inicial', exact: true })).toBeVisible()
  await responsive(page, 'abertura')
  await page.getByRole('button', { name: 'Novo Lançamento', exact: true }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('button', { name: 'Lançamento composto', exact: true }).click()
  await responsive(page, 'modal-composto')
  await dialog.getByRole('button', { name: 'Lançamento simples', exact: true }).click()
  await dialog.getByLabel('Histórico', { exact: true }).fill('Integralização de capital')
  await dialog.getByLabel('Conta a debitar', { exact: true }).selectOption(account('1.1.01.001'))
  await dialog.getByLabel('Conta a creditar', { exact: true }).selectOption(account('3.1.001'))
  await dialog.getByLabel('Valor (R$)').fill('10000,00')
  await accessibility(page)
  await responsive(page, 'modal-simples')
  await dialog.getByRole('button', { name: 'Confirmar lançamento' }).click()
  await expect(dialog).toHaveCount(0)
  await expect(page).toHaveURL(/tipo=diario/)
  await expect(page.getByText('Lançamento 1 confirmado.', { exact: true })).toBeVisible()

  await menu(page, 'Cadastros', 'Plano de Contas')
  await page.getByRole('button', { name: 'Cadastrar conta' }).click()
  await dialog.getByLabel('Código', { exact: true }).fill('1.1.01.999')
  await dialog.getByLabel('Descrição', { exact: true }).fill('Caixa da filial')
  await dialog.getByLabel('Conta de referência').selectOption('1.1.01.001')
  await dialog.getByRole('button', { name: 'Salvar conta' }).click()
  await expect(page.getByText('Conta salva.', { exact: true })).toBeVisible()
  const excel = page.waitForEvent('download')
  await page.getByRole('button', { name: 'Exportar Excel' }).click()
  const planDownload = await excel
  await page.getByLabel('Importar plano Excel').setInputFiles({ name: 'plano.xlsx', mimeType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet', buffer: await readFile((await planDownload.path())!) })
  await page.getByRole('button', { name: 'Importar Excel', exact: true }).click()
  await expect(page.getByText(/Plano importado/)).toBeVisible()
  await responsive(page, 'plano')

  await menu(page, 'Estoque', 'Produtos')
  await page.getByLabel('Código', { exact: true }).fill('PEPS-01')
  await page.getByLabel('Descrição', { exact: true }).fill('Mercadoria SysFati')
  await page.getByLabel('Unidade de medida').fill('UN')
  await operation(page, 'Cadastrar produto')
  await responsive(page, 'produtos')
  await page.getByRole('link', { name: 'Mercadoria SysFati', exact: true }).click()
  await responsive(page, 'entradas-saidas')
  for (const [purchase, quantity, unit, history] of [[true, '10', '10,00', 'Lote A'], [true, '10', '12,00', 'Lote B'], [false, '12', '20,00', 'Venda PEPS']] as const) {
    await page.getByRole('button', { name: purchase ? 'Registrar compra' : 'Registrar venda' }).click()
    await page.getByLabel('Quantidade', { exact: true }).fill(quantity)
    await page.getByLabel(purchase ? 'Custo unitário' : 'Preço unitário', { exact: true }).fill(unit)
    await page.getByLabel('Contrapartida', { exact: true }).selectOption(account('1.1.01.001'))
    await page.getByLabel('Histórico', { exact: true }).fill(history)
    await operation(page, purchase ? 'Compra de mercadorias' : 'Venda de mercadorias')
    await expect(page.getByText(/Saldo atualizado:/)).toBeVisible()
    if (!purchase) await expect(page.locator('dl div').filter({ has: page.getByText('CMV (PEPS)', { exact: true }) })).toContainText('124,00')
    await page.getByRole('button', { name: 'Voltar à ficha' }).click()
  }
  const product = page.url().split('/').at(-1)!
  await menu(page, 'Estoque', 'Ficha PEPS')
  await page.getByLabel('Produto', { exact: true }).selectOption(product)
  await expect(page.getByRole('region', { name: 'Ficha PEPS por lote' })).toContainText('96,00')
  await expect(page.locator('dl div').filter({ has: page.getByText('Quantidade', { exact: true }) })).toContainText('8,000000')
  await accessibility(page)
  await responsive(page, 'estoque-peps')

  const queries = '?inicio=2027-01-01&fim=2027-01-31'
  const dfc = await (await page.request.get(reportBase + '/dfc' + queries)).json()
  expect(dfc.reconciliado).toBe(true)
  expect(String(dfc.operacional)).toMatch(/^20(?:\.00)?$/)
  expect(String(dfc.financiamento)).toMatch(/^10000(?:\.00)?$/)
  expect(String(dfc.saldoFinal)).toMatch(/^10020(?:\.00)?$/)
  const bp = await (await page.request.get(reportBase + '/bp?dataBase=2027-01-31')).json()
  expect(bp.ativo).toBe('10116.00')
  expect(bp.passivo).toMatch(/^0(?:\.0+)?$/)
  expect(bp.patrimonioLiquido).toBe('10116.00')
  expect(bp.equilibrado).toBe(true)
  const dre = await (await page.request.get(reportBase + '/dre' + queries)).json()
  expect(dre.linhas.find((line: { rubrica: string }) => line.rubrica === 'RESULTADO_LIQUIDO').valorDemonstrado).toBe('116.00')
  await page.getByText('Lotes consumidos', { exact: true }).click()
  await expect(page.locator('details[open]')).toContainText('100,00')
  await expect(page.locator('details[open]')).toContainText('24,00')
  const diario = await (await page.request.get(reportBase + '/diario' + queries)).json()
  expect(diario.lancamentos).toHaveLength(4)
  for (const [group, label] of [['Livros Contábeis', 'Livro Diário'], ['Livros Contábeis', 'Livro Razão'], ['Relatórios', 'Balancete de Verificação'], ['Relatórios', 'Balanço Patrimonial'], ['Relatórios', 'DRE'], ['Relatórios', 'DFC * Método Direto']]) {
    await menu(page, group!, label!)
    if (label === 'Livro Razão') await page.getByLabel('Conta contábil', { exact: true }).selectOption(account('1.1.01.001'))
    for (const button of ['Exportar Excel', 'Baixar PDF']) {
      const downloaded = page.waitForEvent('download')
      await page.getByRole('button', { name: button }).click()
      const file = await downloaded
      expect(file.suggestedFilename()).toMatch(/^sysfati-/)
      await mkdir('.validation/evidencias/sysfati-hom/exportacoes', { recursive: true })
      const type = new URL(page.url()).searchParams.get('tipo')!
      await file.saveAs(`.validation/evidencias/sysfati-hom/exportacoes/${type}.${button === 'Baixar PDF' ? 'pdf' : 'xlsx'}`)
    }
    await accessibility(page)
    await responsive(page, `relatorio-${label!.replaceAll('*', '-')}`)
  }
  for (const width of [1920, 1366, 390]) {
    await page.setViewportSize({ width, height: 900 })
    await accessibility(page)
    await capture(page, `dfc-${width}`)
  }
  await page.setViewportSize({ width: 1366, height: 768 })
  await menu(page, 'Estoque', 'Entradas e Saídas')
  await page.getByLabel('Produto', { exact: true }).selectOption(product)
  await page.getByRole('button', { name: 'Preparar estorno', exact: true }).click()
  await page.getByLabel('Histórico do estorno', { exact: true }).fill('Estorno da venda para homologação')
  await operation(page, 'Estornar movimento')
  await expect(page.locator('dl div').filter({ has: page.getByText('Quantidade', { exact: true }) })).toContainText('20,000000')
  const bpReversed = await (await page.request.get(reportBase + '/bp?dataBase=2027-01-31')).json()
  expect(bpReversed.ativo).toBe('10000.00')
  const dfcReversed = await (await page.request.get(reportBase + '/dfc' + queries)).json()
  expect(dfcReversed.saldoFinal).toBe('9780.00')
  await page.getByRole('link', { name: 'Fechamento e continuidade', exact: true }).click()
  await expect(page.getByRole('button', { name: 'Confirmar fechamento e transferir saldos', exact: true })).toBeEnabled()
  await responsive(page, 'fechamento')
  await operation(page, 'Confirmar fechamento e transferir saldos')
  await page.getByRole('button', { name: 'Abrir Livro Diário de 2028' }).click()
  await expect(page).toHaveURL(/tipo=diario/)
  const successor = await page.getByLabel('Exercício', { exact: true }).inputValue()
  await writeFile('.validation/hom-context.json', JSON.stringify({ email, company, year, successor, product }))
  await menu(page, 'Estoque', 'Posição de Estoque')
  await expect(page.getByRole('region', { name: 'Posição de Estoque' })).toContainText('220,00')
  await responsive(page, 'posicao-continuidade')
  await page.getByRole('link', { name: 'Trocar Empresa', exact: true }).click()
  await responsive(page, 'selecao-empresa')
  await page.getByRole('link', { name: /Nova empresa/ }).click()
  await page.getByLabel('Razão social').fill('Outra empresa isolada')
  await page.locator('input[type=month]').fill('2027-01')
  await page.getByRole('button', { name: 'Cadastrar empresa' }).click()
  await expect(page.locator('.header-company')).toContainText('Outra empresa isolada')
  await menu(page, 'Livros Contábeis', 'Livro Diário')
  await expect(page.getByText('Nenhum lançamento escriturado no recorte')).toBeVisible()
  expect(errors).toEqual([])
})
