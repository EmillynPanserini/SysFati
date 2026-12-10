import { randomUUID } from 'node:crypto'
import { readFile } from 'node:fs/promises'
import { expect, type Page } from '@playwright/test'

/** Utilitários comuns dos testes com API real (seletores por papel e rótulo da interface vigente). */
export type Contexto = { company: string; year: string; base: string; reportBase: string; account: (codigo: string) => string }

export function vigiarFalhas(page: Page) {
  const falhas: string[] = []
  page.on('pageerror', error => falhas.push(error.message))
  return falhas
}

export async function cadastrarEEntrar(page: Page, nome: string) {
  const senha = 'Senha de teste isolado SysFati'
  await page.goto('/cadastro')
  await page.getByLabel('Nome', { exact: true }).fill(nome)
  await page.getByLabel('E-mail').fill(`sysfati-${randomUUID()}@example.test`)
  await page.getByLabel('Senha', { exact: true }).fill(senha)
  await page.getByRole('button', { name: 'Criar conta' }).click()
  await expect(page.getByText(/Conta criada/)).toBeVisible()
  await page.getByLabel('Senha', { exact: true }).fill(senha)
  await page.getByRole('button', { name: 'Entrar', exact: true }).click()
  await expect(page.getByRole('link', { name: 'Cadastrar empresa', exact: true })).toBeVisible()
}

export async function cadastrarEmpresa(page: Page, razaoSocial: string, inicio = '2027-01'): Promise<Contexto> {
  const link = page.getByRole('link', { name: 'Cadastrar empresa', exact: true })
  if (await link.count()) await link.click()
  else {
    await page.getByRole('link', { name: 'Trocar Empresa', exact: true }).click()
    await page.getByRole('link', { name: /Nova empresa/ }).first().click()
  }
  await page.getByLabel('Razão social').fill(razaoSocial)
  await page.locator('input[type=month]').fill(inicio)
  await page.getByRole('button', { name: 'Cadastrar empresa' }).click()
  await expect(page.locator('.header-company')).toContainText(razaoSocial)
  await expect(page.getByLabel('Competência', { exact: true })).toBeEnabled()
  return contexto(page)
}

export async function contexto(page: Page): Promise<Contexto> {
  const company = await page.getByLabel('Empresa', { exact: true }).inputValue()
  const year = await page.getByLabel('Exercício', { exact: true }).inputValue()
  const base = `/api/v1/empresas/${company}`
  const plan = await api<{ contas: { id: string; codigo: string }[] }>(page, base + '/plano-contas')
  return {
    company, year, base, reportBase: `${base}/exercicios/${year}/relatorios`,
    account: codigo => plan.contas.find(c => c.codigo === codigo)!.id,
  }
}

export async function api<T>(page: Page, url: string): Promise<T> {
  const response = await page.request.get(url)
  expect(response.status(), url).toBe(200)
  return await response.json() as T
}

export async function menu(page: Page, grupo: string, item: string) {
  await page.locator('summary').filter({ hasText: grupo }).click()
  await page.getByRole('navigation', { name: 'Navegação principal' }).getByRole('link', { name: item, exact: true }).click()
}

/** Ação com confirmação em modal (padrão das operações de estoque e fechamento). */
export async function operar(page: Page, rotulo: string) {
  await page.getByRole('button', { name: rotulo, exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: /^Confirmar/ }).click()
}

export async function lancamentoSimples(page: Page, data: string, historico: string, debito: string, credito: string, valor: string) {
  await page.getByRole('button', { name: 'Novo Lançamento', exact: true }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('Data', { exact: true }).fill(data)
  await dialog.getByLabel('Histórico', { exact: true }).fill(historico)
  await dialog.getByLabel('Conta a debitar', { exact: true }).selectOption(debito)
  await dialog.getByLabel('Conta a creditar', { exact: true }).selectOption(credito)
  await dialog.getByLabel('Valor (R$)').fill(valor)
  await dialog.getByRole('button', { name: 'Confirmar lançamento' }).click()
  await expect(dialog).toHaveCount(0)
  await expect(page.getByText(/Lançamento \d+ confirmado\./)).toBeVisible()
}

/** Exporta PDF e Excel do relatório aberto e confere a assinatura de cada arquivo. */
export async function exportar(page: Page) {
  for (const [botao, assinatura] of [['Baixar PDF', '%PDF-'], ['Exportar Excel', 'PK']] as const) {
    const download = page.waitForEvent('download')
    await page.getByRole('button', { name: botao }).click()
    const arquivo = await download
    expect(arquivo.suggestedFilename()).toMatch(/^sysfati-/)
    const bytes = await readFile((await arquivo.path())!)
    expect(bytes.subarray(0, assinatura.length).toString()).toBe(assinatura)
  }
}

export async function fecharExercicio(page: Page, proximo: number) {
  await page.getByRole('link', { name: 'Fechamento e continuidade', exact: true }).click()
  await expect(page.getByRole('button', { name: 'Confirmar fechamento e transferir saldos', exact: true })).toBeEnabled()
  await operar(page, 'Confirmar fechamento e transferir saldos')
  await page.getByRole('button', { name: `Abrir Livro Diário de ${proximo}` }).click()
  await expect(page).toHaveURL(/tipo=diario/)
  return await page.getByLabel('Exercício', { exact: true }).inputValue()
}

type Balancete = { linhas: { conta: { codigo: string }; saldos: { saldoFinal: { valor: string } } }[] }
export async function saldos(page: Page, reportBase: string, inicio: string, fim: string) {
  const balancete = await api<Balancete>(page, `${reportBase}/balancete?inicio=${inicio}&fim=${fim}`)
  return Object.fromEntries(balancete.linhas.map(l => [l.conta.codigo, Number(l.saldos.saldoFinal.valor)]))
}

export const dinheiro = (valor: string) => new RegExp('R\\$\\s*' + valor.replace('.', '\\.'))
