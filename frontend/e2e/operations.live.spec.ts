import { expect, test, type Page } from '@playwright/test'
import { accessibility } from './visual'
import { api, cadastrarEEntrar, cadastrarEmpresa, dinheiro, exportar, fecharExercicio, lancamentoSimples, menu, operar, saldos, vigiarFalhas } from './live'

const CAIXA = '1.1.01.001'
const MERCADORIAS = '1.1.03.001'
const CAPITAL = '3.1.001'

async function movimento(page: Page, compra: boolean, quantidade: string, unitario: string, historico: string, contrapartida: string) {
  await page.getByRole('button', { name: compra ? 'Registrar compra' : 'Registrar venda' }).click()
  await page.getByLabel('Quantidade', { exact: true }).fill(quantidade)
  await page.getByLabel(compra ? 'Custo unitário' : 'Preço unitário', { exact: true }).fill(unitario)
  await page.getByLabel('Contrapartida', { exact: true }).selectOption(contrapartida)
  await page.getByLabel('Histórico', { exact: true }).fill(historico)
  await operar(page, compra ? 'Compra de mercadorias' : 'Venda de mercadorias')
}

const quantidade = (page: Page) => page.locator('dl div').filter({ has: page.getByText('Quantidade', { exact: true }) })

test('estoque integrado com API real: PEPS, CMV, livros, relatórios, estorno, conciliação e continuidade', async ({ page }) => {
  test.setTimeout(300_000)
  page.setDefaultTimeout(15_000)
  await page.setViewportSize({ width: 1366, height: 768 })
  const falhas = vigiarFalhas(page)
  await cadastrarEEntrar(page, 'Operações SysFati')
  const c = await cadastrarEmpresa(page, 'Comércio PEPS Ltda.')
  await lancamentoSimples(page, '2027-01-02', 'Integralização de capital', c.account(CAIXA), c.account(CAPITAL), '1.000,00')

  // Cadastro de produto.
  await menu(page, 'Estoque', 'Produtos')
  await page.getByLabel('Código', { exact: true }).fill('PEPS-REF')
  await page.getByLabel('Descrição', { exact: true }).fill('Mercadoria de referência')
  await page.getByLabel('Unidade de medida').fill('UN')
  await operar(page, 'Cadastrar produto')
  await page.getByRole('link', { name: 'Mercadoria de referência', exact: true }).click()
  const produto = page.url().split('/').at(-1)!

  // Cenário de referência: 10 × 10,00 e 10 × 12,00; saída de 12 unidades a 20,00.
  await movimento(page, true, '10', '10,00', 'Lote A', c.account(CAIXA))
  await expect(page.getByText(/Saldo atualizado:/)).toBeVisible()
  await page.getByRole('button', { name: 'Voltar à ficha' }).click()
  await movimento(page, true, '10', '12,00', 'Lote B', c.account(CAIXA))
  await page.getByRole('button', { name: 'Voltar à ficha' }).click()
  await movimento(page, false, '12', '20,00', 'Venda PEPS', c.account(CAIXA))
  await expect(page.locator('dl div').filter({ has: page.getByText('CMV (PEPS)', { exact: true }) })).toContainText('124,00')
  await page.getByRole('button', { name: 'Voltar à ficha' }).click()

  // Prevenção de estoque negativo: restam 8 unidades; a saída de 9 é recusada sem alterar o saldo.
  await movimento(page, false, '9', '20,00', 'Venda acima do saldo', c.account(CAIXA))
  await expect(page.getByText('Estoque insuficiente para a saída.')).toBeVisible()
  await page.keyboard.press('Escape')

  // Ficha PEPS: lotes consumidos (10 × 10,00 = 100,00 e 2 × 12,00 = 24,00) e saldo 8 un. / R$ 96,00.
  await menu(page, 'Estoque', 'Ficha PEPS')
  await page.getByLabel('Produto', { exact: true }).selectOption(produto)
  await expect(page.getByRole('region', { name: 'Ficha PEPS por lote' })).toContainText('96,00')
  await expect(quantidade(page)).toContainText('8,000000')
  await page.getByText('Lotes consumidos', { exact: true }).click()
  await expect(page.locator('details[open]')).toContainText('100,00')
  await expect(page.locator('details[open]')).toContainText('24,00')
  await accessibility(page)

  // Posição de estoque.
  await menu(page, 'Estoque', 'Posição de Estoque')
  const posicao = page.getByRole('region', { name: 'Posição de Estoque' })
  await expect(posicao).toContainText('96,00')
  await expect(posicao).toContainText(/8(,0+)?\b/)

  // Integração contábil: Diário com as operações de estoque, Razão de Mercadorias, BP e DRE.
  const periodo = '?inicio=2027-01-01&fim=2027-01-31'
  const diario = await api<{ lancamentos: { origem?: string; referencia?: { origem?: string } }[] }>(page, c.reportBase + '/diario' + periodo)
  expect(diario.lancamentos).toHaveLength(4)
  let s = await saldos(page, c.reportBase, '2027-01-01', '2027-01-31')
  expect([s[CAIXA], s[MERCADORIAS]]).toEqual([1020, 96])
  const bp = await api<{ ativo: string; equilibrado: boolean }>(page, c.reportBase + '/bp?dataBase=2027-01-31')
  expect([bp.ativo, bp.equilibrado]).toEqual(['1116.00', true])
  const dre = await api<{ linhas: { rubrica: string; valorDemonstrado: string }[] }>(page, c.reportBase + '/dre' + periodo)
  const rubrica = (nome: string) => dre.linhas.find(l => l.rubrica === nome)!.valorDemonstrado
  expect([rubrica('RECEITA_BRUTA'), rubrica('CUSTOS'), rubrica('RESULTADO_LIQUIDO')]).toEqual(['240.00', '-124.00', '116.00'])

  await menu(page, 'Livros Contábeis', 'Livro Diário')
  await expect(page.getByRole('region', { name: 'Livro Diário' })).toContainText('Venda PEPS')
  await menu(page, 'Livros Contábeis', 'Livro Razão')
  await page.getByLabel('Conta contábil', { exact: true }).selectOption(c.account(MERCADORIAS))
  await expect(page.getByRole('group', { name: 'Saldos da conta' })).toContainText(dinheiro('96,00'))
  await exportar(page)
  await menu(page, 'Relatórios', 'Balanço Patrimonial')
  await expect(page.locator('main')).toContainText(dinheiro('1.116,00'))
  await menu(page, 'Relatórios', 'DRE')
  await expect(page.locator('main')).toContainText(dinheiro('124,00'))
  await expect(page.locator('main')).toContainText(dinheiro('116,00'))

  // Conciliação entre estoque físico e contábil.
  await page.getByRole('link', { name: 'Fechamento e continuidade', exact: true }).click()
  await page.getByLabel('Data-base da conciliação').fill('2027-01-31')
  await page.getByRole('button', { name: 'Consultar conciliação' }).click()
  const conciliacao = page.getByRole('region', { name: 'Conciliação operacional' })
  await expect(conciliacao).toContainText('Mercadorias')
  await expect(conciliacao).toContainText('Conciliado')

  // Estorno da venda: quantidade e custo retornam; CMV e receita são revertidos.
  await menu(page, 'Estoque', 'Entradas e Saídas')
  await page.getByLabel('Produto', { exact: true }).selectOption(produto)
  await page.getByRole('button', { name: 'Preparar estorno', exact: true }).click()
  await page.getByLabel('Histórico do estorno', { exact: true }).fill('Estorno da venda PEPS')
  await operar(page, 'Estornar movimento')
  await expect(quantidade(page)).toContainText('20,000000')
  s = await saldos(page, c.reportBase, '2027-01-01', '2027-01-31')
  expect([s[CAIXA], s[MERCADORIAS]]).toEqual([780, 220])
  const dreEstornada = await api<{ linhas: { rubrica: string; valorDemonstrado: string }[] }>(page, c.reportBase + '/dre' + periodo)
  expect(Number(dreEstornada.linhas.find(l => l.rubrica === 'RESULTADO_LIQUIDO')!.valorDemonstrado)).toBe(0)

  // Continuidade: o estoque e a conta Mercadorias seguem para o exercício seguinte.
  const sucessor = await fecharExercicio(page, 2028)
  const destino = await saldos(page, `${c.base}/exercicios/${sucessor}/relatorios`, '2028-01-01', '2028-01-31')
  expect([destino[CAIXA], destino[MERCADORIAS]]).toEqual([780, 220])
  await menu(page, 'Estoque', 'Posição de Estoque')
  await expect(page.getByRole('region', { name: 'Posição de Estoque' })).toContainText('220,00')
  expect(falhas).toEqual([])
})
