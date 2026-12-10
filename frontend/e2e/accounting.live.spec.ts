import { expect, test } from '@playwright/test'
import { accessibility } from './visual'
import { api, cadastrarEEntrar, cadastrarEmpresa, dinheiro, exportar, fecharExercicio, lancamentoSimples, menu, saldos, vigiarFalhas } from './live'

const CAIXA = '1.1.01.001'
const EDIFICACOES = '1.2.03.002'
const DEPRECIACAO = '1.2.03.101'
const FORNECEDORES = '2.1.01.001'
const CAPITAL = '3.1.001'
const RECEITA = '4.1.001'
const DESPESA_DEPRECIACAO = '6.2.006'

test('escrituração completa com API real: contexto, plano, abertura, lançamentos, estorno, livros, relatórios e continuidade', async ({ page }) => {
  test.setTimeout(300_000)
  page.setDefaultTimeout(15_000)
  await page.setViewportSize({ width: 1366, height: 768 })
  const falhas = vigiarFalhas(page)

  // Login, cadastro de empresa e Contexto contábil.
  await cadastrarEEntrar(page, 'Escrituração SysFati')
  const a = await cadastrarEmpresa(page, 'Escrituração Alfa Ltda.')
  const contexto = page.getByRole('region', { name: 'Contexto contábil' })
  await expect(contexto).toBeVisible()
  await expect(page.getByLabel('Exercício', { exact: true }).locator('option:checked')).toHaveText(/2027/)

  // Plano de contas: consulta e exportação Excel.
  await menu(page, 'Cadastros', 'Plano de Contas')
  await expect(page.getByRole('row', { name: /Caixa Geral/ }).first()).toBeVisible()
  await expect(page.getByRole('row', { name: new RegExp(DEPRECIACAO.replaceAll('.', '\\.')) }).first()).toBeVisible()
  await accessibility(page)

  // Balancete Inicial com imobilizado e depreciação acumulada (sem módulo patrimonial).
  await menu(page, 'Cadastros', 'Balancete Inicial')
  for (const [rotulo, valor] of [[`Saldo devedor de ${CAIXA}`, '1.000,00'], [`Saldo devedor de ${EDIFICACOES}`, '500,00'],
    [`Saldo credor de ${DEPRECIACAO}`, '100,00'], [`Saldo credor de ${CAPITAL}`, '1.400,00']] as const) {
    await page.getByLabel(rotulo, { exact: true }).fill(valor)
  }
  await page.getByLabel('Histórico', { exact: true }).fill('Abertura com imobilizado')
  await page.getByRole('button', { name: 'Revisar abertura' }).click()
  await page.getByRole('dialog').getByRole('button', { name: 'Registrar abertura' }).click()
  await expect(page.getByText(/Abertura registrada/)).toBeVisible()

  // Lançamento simples: venda à vista; depreciação manual.
  await lancamentoSimples(page, '2027-01-10', 'Venda à vista', a.account(CAIXA), a.account(RECEITA), '300,00')
  await lancamentoSimples(page, '2027-01-31', 'Depreciação do mês', a.account(DESPESA_DEPRECIACAO), a.account(DEPRECIACAO), '10,00')

  // Lançamento composto: aquisição de imobilizado parte à vista, parte a prazo.
  await page.getByRole('button', { name: 'Novo Lançamento', exact: true }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('button', { name: 'Lançamento composto', exact: true }).click()
  await dialog.getByLabel('Data', { exact: true }).fill('2027-01-15')
  await dialog.getByLabel('Histórico', { exact: true }).fill('Aquisição de edificação')
  await dialog.getByRole('button', { name: 'Adicionar partida', exact: true }).click()
  for (const [n, conta, natureza, valor] of [[1, EDIFICACOES, 'DEBITO', '200,00'], [2, CAIXA, 'CREDITO', '50,00'], [3, FORNECEDORES, 'CREDITO', '150,00']] as const) {
    await dialog.getByLabel(`Conta da partida ${n}`, { exact: true }).selectOption(a.account(conta))
    await dialog.getByLabel(`Natureza da partida ${n}`, { exact: true }).selectOption(natureza)
    await dialog.getByLabel(`Valor da partida ${n} (R$)`, { exact: true }).fill(valor)
  }
  await dialog.getByRole('button', { name: 'Confirmar lançamento' }).click()
  await expect(dialog).toHaveCount(0)
  await expect(page.getByText(/Lançamento \d+ confirmado\./)).toBeVisible()

  // Estorno da venda a partir do Livro Diário.
  await menu(page, 'Livros Contábeis', 'Livro Diário')
  const diario = page.getByRole('region', { name: 'Livro Diário' })
  await diario.getByRole('row', { name: /Venda à vista/ }).getByRole('button', { name: /^Exibir/ }).click()
  await page.getByRole('link', { name: 'Preparar estorno', exact: true }).click()
  await page.getByLabel('Histórico', { exact: true }).fill('Estorno da venda')
  await page.getByRole('button', { name: 'Criar rascunho de estorno' }).click()
  await page.getByRole('button', { name: 'Confirmar estorno', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: 'Confirmar estorno', exact: true }).click()
  await expect(page.getByRole('heading', { name: /^Lançamento nº \d+$/ })).toBeVisible()
  await page.getByRole('link', { name: 'Consultar lançamento original' }).click()
  await expect(page.getByText('Estornado', { exact: true })).toBeVisible()

  // Saldos do Balancete na API: débito menos crédito (contas credoras negativas).
  // Valores esperados: Caixa 1000 + 300 − 50 − 300 = 950; Edificações 700; Depreciação −110;
  // Fornecedores 150; Capital 1400; resultado −10 (receita estornada e depreciação de 10).
  const periodo = '?inicio=2027-01-01&fim=2027-01-31'
  const s = await saldos(page, a.reportBase, '2027-01-01', '2027-01-31')
  expect([s[CAIXA], s[EDIFICACOES], s[DEPRECIACAO], s[FORNECEDORES], s[CAPITAL], s[RECEITA]]).toEqual([950, 700, -110, -150, -1400, 0])
  const bp = await api<{ ativo: string; passivo: string; patrimonioLiquido: string; equilibrado: boolean }>(page, a.reportBase + '/bp?dataBase=2027-01-31')
  expect([bp.ativo, bp.passivo, bp.patrimonioLiquido, bp.equilibrado]).toEqual(['1540.00', '150.00', '1390.00', true])
  const dre = await api<{ linhas: { rubrica: string; valorDemonstrado: string }[] }>(page, a.reportBase + '/dre' + periodo)
  expect(dre.linhas.find(l => l.rubrica === 'RESULTADO_LIQUIDO')!.valorDemonstrado).toBe('-10.00')
  // A aquisição composta (caixa e fornecedor contra imobilizado) aguarda classificação manual na DFC.
  await menu(page, 'Relatórios', 'DFC * Método Direto')
  await expect(page.getByRole('heading', { name: /^Classificar fluxo nº/ })).toBeVisible()
  await page.getByLabel('Investimento (R$)', { exact: true }).fill('-50,00')
  await page.getByRole('button', { name: 'Salvar classificação' }).click()
  await expect(page.getByText('Variação de caixa conciliada.')).toBeVisible()
  const dfc = await api<{ reconciliado: boolean; saldoFinal: string; investimento: string }>(page, a.reportBase + '/dfc' + periodo)
  expect([dfc.reconciliado, Number(dfc.saldoFinal), Number(dfc.investimento)]).toEqual([true, 950, -50])

  // Livros e relatórios na interface, com os valores apresentados e exportação PDF/Excel.
  const telas: [string, string, RegExp][] = [
    ['Livros Contábeis', 'Livro Diário', /Aquisição de edificação/],
    ['Livros Contábeis', 'Livro Razão', dinheiro('950,00')],
    ['Relatórios', 'Balancete de Verificação', /Equilíbrio contábil/],
    ['Relatórios', 'Balanço Patrimonial', dinheiro('1.540,00')],
    ['Relatórios', 'DRE', /−\s*R\$\s*10,00|-R\$\s*10,00|R\$\s*-10,00/],
    ['Relatórios', 'DFC * Método Direto', dinheiro('950,00')],
  ]
  for (const [grupo, item, esperado] of telas) {
    await menu(page, grupo, item)
    if (item === 'Livro Razão') await page.getByLabel('Conta contábil', { exact: true }).selectOption(a.account(CAIXA))
    await expect(page.locator('main')).toContainText(esperado)
    await exportar(page)
  }
  await expect(page.getByRole('region', { name: 'Conciliação de caixa' })).toContainText(/Investimento\s*−R\$\s*50,00/)

  // Fechamento e continuidade: saldos patrimoniais transportados, resultado encerrado.
  const sucessor = await fecharExercicio(page, 2028)
  const destino = await saldos(page, `${a.base}/exercicios/${sucessor}/relatorios`, '2028-01-01', '2028-01-31')
  expect([destino[CAIXA], destino[EDIFICACOES], destino[DEPRECIACAO], destino[FORNECEDORES], destino[CAPITAL]]).toEqual([950, 700, -110, -150, -1400])
  expect(destino[DESPESA_DEPRECIACAO] ?? 0).toBe(0)

  // Troca de empresa preserva o isolamento e a sessão.
  await cadastrarEmpresa(page, 'Escrituração Beta Ltda.')
  await menu(page, 'Livros Contábeis', 'Livro Diário')
  await expect(page.getByText('Nenhum lançamento escriturado no recorte')).toBeVisible()
  await page.getByRole('link', { name: 'Trocar Empresa', exact: true }).click()
  await page.getByRole('button', { name: 'Selecionar Escrituração Alfa Ltda.' }).click()
  await expect(page.locator('.header-company')).toContainText('Escrituração Alfa Ltda.')
  expect(falhas).toEqual([])
})
