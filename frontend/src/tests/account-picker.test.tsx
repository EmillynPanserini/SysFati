import { cleanup, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, expect, it } from 'vitest'
import { eligible, accountSearchText, matchesAccount } from '../features/accounting/model'
import type { Account } from '../features/accounting/types'
import { PlanAccount, purchaseAccounts } from '../features/operations/shared'

const defaults: Omit<Account, 'id' | 'codigo' | 'descricao'> = {
  ativa: true, tipo: 'ANALITICA', natureza: 'DEVEDORA', grupo: 'ATIVO',
  classificacaoBP: null, classificacaoDRE: null, contaPaiId: null, redutora: false, contaReduzidaId: null,
}
const accounts: Account[] = [
  { ...defaults, id: 'cash', codigo: '1.1.01.001', descricao: 'Caixa Geral' },
  { ...defaults, id: 'bank', codigo: '1.1.01.002', descricao: 'Bancos Conta Movimento' },
  { ...defaults, id: 'credit', codigo: '2.2.02.001', descricao: 'Empréstimos Bancários' },
  { ...defaults, id: 'blocked', codigo: '9.9.99.001', descricao: 'Empréstimos fora da lista' },
]

afterEach(cleanup)

it('filtra contrapartidas elegíveis ao digitar, sem selecionar automaticamente', async () => {
  const user = userEvent.setup()
  render(<PlanAccount accounts={accounts.filter(eligible)} label="Contrapartida" name="contrapartidaId" codes={purchaseAccounts} />)
  const search = screen.getByRole('searchbox', { name: 'Buscar contrapartida' })
  const select = screen.getByRole<HTMLSelectElement>('combobox', { name: 'Contrapartida' })
  await user.type(search, 'EMPRESTIM')
  expect(within(select).getAllByRole('option').map(option => option.textContent)).toEqual([
    'Selecione uma conta', '2.2.02.001 · Empréstimos Bancários',
  ])
  expect(screen.getByText(/1 conta encontrada/)).toBeTruthy()
  expect(select.value).toBe('')
  await user.tab()
  expect(document.activeElement).toBe(select)
  await user.selectOptions(select, 'credit')
  await user.clear(search)
  await user.type(search, '1.1.01.001')
  expect(within(select).getByRole('option', { name: /Caixa Geral/ })).toBeTruthy()
  expect(select.value).toBe('credit')
  await user.clear(search)
  await user.type(search, 'ausente')
  expect(screen.getByText('Nenhuma conta disponível para esta busca.')).toBeTruthy()
  expect(select.value).toBe('credit')
  await user.clear(search)
  expect(within(select).getByRole('option', { name: /Bancos Conta Movimento/ })).toBeTruthy()
  expect(within(select).queryByRole('option', { name: /fora da lista/ })).toBeNull()
})

it('usa o mesmo filtro por código e descrição no plano de contas', () => {
  expect(matchesAccount(accounts[2]!, accountSearchText('   emprestimos BANCÁ '))).toBe(true)
  expect(matchesAccount(accounts[2]!, accountSearchText('2.02.00'))).toBe(true)
})
