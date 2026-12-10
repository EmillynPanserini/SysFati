import { createContext, useContext, useState } from 'react'
import type { ReactNode } from 'react'
import { Link, Outlet, useLocation } from 'react-router'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import type { UseQueryResult } from '@tanstack/react-query'
import { Alert, Button, EmptyState, ErrorState, Input, Loading, Select, useCooldown } from '../../components/ui'
import { ApiError, WriteOutcomeUnknown } from '../../lib/http'
import { normalizeDecimal, formatMoney } from '../../lib/decimal'
import { readField } from '../../hooks/use-command'
import { localDate } from '../../lib/calendar'
import { companyKey, useCompanyContext } from '../companies/context'
import { useSession } from '../auth/session'
import { useAccounting } from '../accounting/queries'
import { AccountingConfirm, AccountPicker, DateValue } from '../accounting/Controls'
import { entryUrl, params } from '../accounting/model'
import type { Account, Entry } from '../accounting/types'
import type { Page, Period } from '../../types/api'
import type { Reversal } from './types'

const cashAccounts = ['1.1.01.001', '1.1.01.002']
export const purchaseAccounts = [...cashAccounts, '2.1.01.001', '2.2.02.001']
export const salesAccounts = [...cashAccounts, '1.1.02.001']

export function useOperationalContext() {
  const context = useCompanyContext()
  const { company, year, period } = context
  const companyId = company?.id ?? ''
  const active = company?.ativa === true
  const open = active && year?.status === 'ABERTO' && period?.status === 'ABERTO'
  return { ...context, companyId, active, open, company,
    calendar: year && period ? { exercicioId: year.id, periodoId: period.id } : undefined,
    scope: companyId + '/' + (year?.id ?? '') + '/' + (period?.id ?? '') }
}

export function useOperationalApi(company: string) {
  const accounting = useAccounting(company)
  const client = useQueryClient()
  const { user } = useSession()
  async function refresh(calendar = false) {
    await Promise.all([
      accounting.invalidate(),
      client.invalidateQueries({ queryKey: ['private', user!.usuarioId, 'audit'] }),
      ...(calendar ? [client.invalidateQueries({ queryKey: [...companyKey(user!.usuarioId, company), 'years'] })] : []),
    ])
  }
  return { ...accounting, refresh }
}

export function useOperationalRead<T>(company: string, suffix: string, enabled = true) {
  const { key, http, base } = useAccounting(company)
  return useQuery({ queryKey: [...key, 'operations', suffix], enabled: !!company && enabled,
    queryFn: ({ signal }) => http.request<T>(base + suffix, { signal }) })
}

export function QueryContent<T>({ query, children }: { query: UseQueryResult<T>; children: (data: T) => ReactNode }) {
  if (query.isPending) return <Loading />
  if (query.isError) return <ErrorState error={query.error} retry={() => void query.refetch()} />
  return <>{children(query.data)}</>
}

type WriteState = { status: 'sending' | 'uncertain' } | { retryAt: number } | undefined
const OperationWrites = createContext<{
  states: Record<string, WriteState>
  set: (title: string, state: WriteState) => void
}>(null!)

export function OperationalRoute() {
  const { scope } = useOperationalContext()
  const { pathname } = useLocation()
  return <OperationalVisit key={pathname + '/' + scope} />
}

function OperationalVisit() {
  const [states, setStates] = useState<Record<string, WriteState>>({})
  return <OperationWrites.Provider value={{ states, set: (title, state) => {
    setStates(previous => ({ ...previous, [title]: state }))
  } }}><Outlet /></OperationWrites.Provider>
}

export function OperationForm<T>({ title, confirm, children, submit, result, refresh, complete = true, compact = false, errorMessage }: {
  title: string
  confirm: string
  children?: ReactNode
  submit: (data: FormData) => Promise<T>
  result: (value: T) => ReactNode
  refresh: () => Promise<void>
  complete?: boolean
  compact?: boolean
  errorMessage?: (error: unknown) => string | undefined
}) {
  const [snapshot, setSnapshot] = useState<() => Promise<T>>()
  const [outcome, setOutcome] = useState<{ value: T }>()
  const writes = useContext(OperationWrites)
  const write = writes.states[title]
  const state = write && 'status' in write ? write.status : undefined
  const blocked = useCooldown(write && 'retryAt' in write ? write.retryAt : undefined)
  return <div className={compact ? 'operation-stack' : 'card form-card'}>
    {!compact && <h2>{title}</h2>}
    {outcome && <Alert tone="success">{result(outcome.value)}</Alert>}
    {state === 'uncertain' && <Alert tone="warning">A operação pode ainda estar em processamento. Confira o estado na consulta antes de iniciar outro envio.
      <div className="error-action"><Button variant="secondary" onClick={() => void refresh()}>Atualizar consultas</Button></div>
    </Alert>}
    {state === 'sending' && <Loading label="Aguardando resposta da operação…" />}
    {blocked > 0 && <p className="hint">Aguarde {blocked} s antes de tentar novamente.</p>}
    {(!complete || !outcome) && state !== 'uncertain' && <form className="form" inert={state === 'sending'} onSubmit={event => {
      event.preventDefault()
      if (state || blocked) return
      const values = new FormData(event.currentTarget)
      setSnapshot(() => () => submit(values))
    }}>
      {children}
      <div><Button type="submit" disabled={blocked > 0}>{title}</Button></div>
    </form>}
    {snapshot && <AccountingConfirm title={'Confirmar ' + title.toLocaleLowerCase('pt-BR')} errorMessage={errorMessage}
      close={() => setSnapshot(undefined)} action={async () => {
        writes.set(title, { status: 'sending' })
        try {
          const value = await snapshot()
          setOutcome({ value })
          writes.set(title, undefined)
        } catch (error) {
          const uncertain = error instanceof WriteOutcomeUnknown
          writes.set(title, uncertain ? { status: 'uncertain' }
            : error instanceof ApiError && error.retryAt ? { retryAt: error.retryAt } : undefined)
          if (!uncertain) throw error
        }
        setSnapshot(undefined)
        await refresh()
      }}><p>{confirm}</p></AccountingConfirm>}
  </div>
}

export function readDecimal(data: FormData, field: string, scale: number, zero = false) {
  try {
    const value = normalizeDecimal(readField(data, field), scale)
    const integer = value.split('.')[0] ?? ''
    if (value.startsWith('-') || integer.length > 19 - scale || (!zero && !/[1-9]/.test(value))) throw new RangeError()
    return value
  } catch {
    throw new ApiError(422, { detail: `Informe ${field === 'quantidade' ? 'uma quantidade' : 'um valor'} ${zero ? 'não negativo' : 'positivo'} com até ${scale} casas decimais e ${19 - scale} dígitos inteiros.` })
  }
}

export function DecimalInput({ label, name, scale, initial }: { label: string; name: string; scale: number; initial?: string }) {
  return <Input label={label} name={name} inputMode="decimal" defaultValue={initial} required
    hint={`Use vírgula para decimais, com até ${scale} casas.`} />
}

export function PlanAccount({ accounts, label, name, codes }: {
  accounts: Account[]; label: string; name: string; codes?: string[]
}) {
  return <AccountPicker accounts={codes ? accounts.filter(account => codes.includes(account.codigo)) : accounts}
    name={name} label={label} />
}

export function ContextDate({ period, label = 'Data contábil', name = 'data', minimum }: {
  period: Period; label?: string; name?: string; minimum?: string
}) {
  const min = minimum && minimum > period.inicio ? minimum : period.inicio
  return <Input label={label} name={name} type="date" min={min} max={period.fim} defaultValue={min <= period.fim ? min : undefined} required />
}

export function EntryReference({ company, id, number, label }: {
  company: string; id?: string | null; number?: string | null; label?: string
}) {
  if (!id) return <span>Sem lançamento contábil</span>
  return <Link className="operation-reference" to={entryUrl({ empresaId: company, id })}>{label ?? (number ? `Lançamento nº ${number}` : 'Consultar lançamento')}</Link>
}

export function ReversalResult({ company, reversal }: { company: string; reversal: Reversal }) {
  return <div><p>Estorno registrado em <DateValue value={reversal.data} />.</p>
    {reversal.lancamentoOriginalId && <p><EntryReference company={company} id={reversal.lancamentoOriginalId} label="Consultar lançamento original" /></p>}
    <EntryReference company={company} id={reversal.lancamentoEstornoId} number={reversal.numeroContabil} />
  </div>
}

export function MoneyValue({ value }: { value?: string | null }) {
  return <span className="money">{formatMoney(value)}</span>
}

export function OpenContextHint() {
  return <Alert>Selecione uma empresa ativa, um exercício aberto e uma competência aberta para registrar operações.</Alert>
}

export function OpeningPicker({ company, year, years }: { company: string; year: string; years: string[] }) {
  const { base, key, http } = useAccounting(company)
  const ids = years.length ? years : [year]
  const query = useQuery({
    queryKey: [...key, 'operations', 'migration-opening', ids], enabled: ids.some(Boolean),
    queryFn: async ({ signal }) => {
      const entries: Entry[] = []
      for (const exercicioId of ids) {
        for (let pagina = 0; ; pagina++) {
          const result = await http.request<Page<Entry>>(base + '/lancamentos' + params({
            exercicioId, status: 'CONFIRMADO', pagina: String(pagina), tamanho: '100',
          }), { signal })
          entries.push(...result.itens.filter(item => item.origem === 'ABERTURA'))
          if (!result.temProxima) break
        }
      }
      return entries
    },
  })
  return <QueryContent query={query}>{entries => entries.length ? <Select name="aberturaId" label="Abertura contábil confirmada" required>
    <option value="">Selecione a abertura</option>
    {entries.map(entry => <option key={entry.id} value={entry.id}>{localDate(entry.data)} · Nº {entry.numero} · {entry.historico}</option>)}
  </Select> : <EmptyState title="Nenhuma abertura confirmada no primeiro exercício"><Link to="/saldos-iniciais">Consultar saldos iniciais</Link></EmptyState>}</QueryContent>
}

export function BatchRows<T>({ children, parse, label, submit, canSubmit = true }: {
  children: ReactNode
  parse: (values: FormData) => T
  label: (row: T) => string
  submit: (rows: T[]) => ReactNode
  canSubmit?: boolean
}) {
  const [rows, setRows] = useState<T[]>([])
  const [error, setError] = useState<unknown>()
  return <>
    <form className="card form-card form" onSubmit={event => {
      event.preventDefault()
      try {
        setError(undefined)
        const row = parse(new FormData(event.currentTarget))
        setRows(current => [...current, row])
      } catch (failure) { setError(failure) }
    }}>
      {error != null && <ErrorState error={error} />}
      {children}
      <div><Button variant="secondary" type="submit">Adicionar à importação</Button></div>
    </form>
    {rows.length > 0 && <section className="card ledger-section">
      <h2>Itens da importação</h2>
      <ul>{rows.map((row, index) => <li key={index}>{label(row)}{' '}
        <Button variant="secondary" onClick={() => setRows(items => items.filter((_, position) => position !== index))}>Remover item {index + 1}</Button>
      </li>)}</ul>
      {canSubmit && submit(rows)}
    </section>}
  </>
}
