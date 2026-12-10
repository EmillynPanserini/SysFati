import { ApiError } from '../../lib/http'
import { normalizeDecimal } from '../../lib/decimal'
import type { Account, Entry, EntryStatus, LineInput, Origin } from './types'

export const origins: Record<Origin, string> = {
  MANUAL: 'Manual', ABERTURA: 'Abertura', ESTORNO: 'Estorno', ESTOQUE: 'Estoque',
  ENCERRAMENTO: 'Encerramento',
}

export const statuses: Record<EntryStatus, string> = {
  RASCUNHO: 'Rascunho', CONFIRMADO: 'Confirmado', ESTORNADO: 'Estornado',
}

export const entryUrl = (entry: Pick<Entry, 'empresaId' | 'id'>) =>
  '/lancamentos/' + encodeURIComponent(entry.empresaId) + '/' + encodeURIComponent(entry.id)

export function eligible(account: Account) {
  return account.ativa && account.tipo === 'ANALITICA'
}

export function accountLabel(account: Pick<Account, 'codigo' | 'descricao'>) {
  return account.codigo + ' · ' + account.descricao
}

export function accountSearchText(value: string) {
  return value.trim().normalize('NFD').replace(/\p{M}/gu, '').toLocaleLowerCase('pt-BR')
}

export function matchesAccount(account: Pick<Account, 'codigo' | 'descricao'>, term: string) {
  return accountSearchText(account.codigo + ' ' + account.descricao).includes(term)
}

const ENUM_ACCENTS: Record<string, string> = {
  nao: 'não', patrimonio: 'patrimônio', liquido: 'líquido', operacao: 'operação', transferencia: 'transferência',
  servico: 'serviço', servicos: 'serviços', variacao: 'variação', receita: 'receita', deducao: 'dedução', deducoes: 'deduções',
}

export function enumLabel(value: string | null | undefined) {
  return value?.toLocaleLowerCase('pt-BR').replaceAll('_', ' ')
    .replace(/\p{L}+/gu, word => ENUM_ACCENTS[word] ?? word)
    .replace(/^./, letter => letter.toUpperCase()) ?? '—'
}

export function cents(value: string) {
  const negative = value.startsWith('-')
  const [whole = '0', fraction = ''] = (negative ? value.slice(1) : value).split('.')
  if (fraction.length > 2) throw new RangeError('Escala superior a centavos.')
  return BigInt(whole + fraction.padEnd(2, '0')) * (negative ? -1n : 1n)
}

export function fromCents(value: bigint) {
  const digits = (value < 0n ? -value : value).toString().padStart(3, '0')
  return (value < 0n ? '-' : '') + digits.slice(0, -2) + '.' + digits.slice(-2)
}

export function totals(lines: LineInput[]) {
  let debit = 0n
  let credit = 0n
  for (const line of lines) {
    if (line.tipo === 'DEBITO') debit += cents(line.valor)
    else credit += cents(line.valor)
  }
  return { debit, credit, difference: debit - credit, balanced: lines.length >= 2 && debit === credit }
}

export function readAmount(input: string) {
  try {
    const amount = normalizeDecimal(input, 2)
    if (cents(amount) <= 0n || (amount.split('.')[0]?.length ?? 0) > 17) throw new RangeError()
    return amount
  } catch {
    throw new ApiError(422, { detail: 'Informe um valor positivo com até 17 dígitos inteiros e duas casas decimais.',
      fieldErrors: [{ field: 'valor', message: 'Use um valor positivo, por exemplo 1.234,56.' }] })
  }
}

export function openingReady(lines: LineInput[]) {
  return totals(lines).balanced && new Set(lines.map(line => line.contaId)).size === lines.length
}

export function params(values: Record<string, string>) {
  const query = new URLSearchParams(Object.entries(values).filter(([, value]) => value !== ''))
  return '?' + query.toString()
}
