import { useState } from 'react'
import { useNavigate } from 'react-router'
import { ActionLink, Alert, Button, DataTable, ErrorState, Input, Loading, PageHeader, useCooldown } from '../../components/ui'
import { readField, useCommand } from '../../hooks/use-command'
import { WriteOutcomeUnknown } from '../../lib/http'
import { yearPath, useCompanyContext } from '../companies/context'
import type { Company, FiscalYear, Period } from '../../types/api'
import { AccountingConfirm, BalanceSummary, ContextRequired, DateValue, useDraftGuard } from './Controls'
import { entriesParent } from './EntriesPage'
import { eligible, entryUrl, openingReady, readAmount } from './model'
import { useAccounting, useOpeningEligibility, usePlan } from './queries'
import type { Entry, LineInput, OpeningResult } from './types'

export function EntryFormPage({ opening = false }: { opening?: boolean }) {
  const { company, year, period, years } = useCompanyContext()
  const first = !!year && !!years.data && !years.data.some(other => other.ano < year.ano)
  return <>
    <PageHeader title={opening ? 'Balancete Inicial' : 'Novo lançamento'} parent={entriesParent}
      description={opening ? 'Importe os saldos anteriores quando houver uma posição contábil a registrar.' : 'Salve o cabeçalho. Depois, inclua as partidas no rascunho.'} />
    {!company || !year || !period ? <ContextRequired year /> :
      !company.ativa || year.status !== 'ABERTO' || period.status !== 'ABERTO' ? <Alert>Selecione uma empresa ativa, um exercício aberto e uma competência aberta.</Alert> :
      opening && !first ? <Alert>A abertura manual é permitida apenas no primeiro exercício da empresa.</Alert> :
      opening ? <OpeningForm key={company.id + period.id} company={company} year={year} period={period} /> :
        <DraftForm key={company.id + period.id} company={company} year={year} period={period} />}
  </>
}

export function DraftForm({ company, year, period, original }: {
  company: Company; year: FiscalYear; period: Period; original?: Entry
}) {
  const { http, base, invalidate } = useAccounting(company.id)
  const command = useCommand()
  const blocked = useCooldown(command.retryAt)
  const uncertain = command.error instanceof WriteOutcomeUnknown
  const navigate = useNavigate()
  const [dirty, setDirty] = useState(false)
  const from = original && original.data > period.inicio ? original.data : period.inicio
  const release = useDraftGuard(dirty, command.pending)
  if (from > period.fim) return <Alert>Escolha uma competência de destino igual ou posterior à data do lançamento original.</Alert>
  return <form className="card form-card form" aria-busy={command.pending} onChange={() => setDirty(true)} onSubmit={event => {
    if (uncertain) { event.preventDefault(); return }
    void command.run(event, async data => {
    const inputs = { data: readField(data, 'data'), historico: readField(data, 'historico') }
    const entry = await http.request<Entry>(base + '/lancamentos' + (original ? '/' + original.id + '/estornos' : ''), {
      method: 'POST', body: original
        ? { ...inputs, exercicioDestinoId: year.id, periodoDestinoId: period.id }
        : { ...inputs, exercicioId: year.id, periodoId: period.id },
    })
    release()
    setDirty(false)
    void invalidate()
    navigate(entryUrl(entry), { replace: true })
    })
  }}>
    <p><strong>{company.razaoSocial}</strong> · {year.ano} · <DateValue value={period.inicio} /> a <DateValue value={period.fim} /></p>
    {original && <Alert>As partidas serão invertidas pelo SysFati. A escrituração muda após a confirmação do estorno.</Alert>}
    {command.error != null && <ErrorState error={command.error} />}
    {uncertain && <Alert tone="warning">O envio pode ainda estar em processamento. Consulte a listagem antes de abrir um novo formulário.</Alert>}
    <fieldset disabled={command.pending} className="form clean-fieldset">
      <Input label="Data contábil" name="data" type="date" min={from} max={period.fim} defaultValue={from} required error={command.fields.data} />
      <Input label="Histórico" name="historico" required error={command.fields.historico} />
      <div className="actions">
        <Button type="submit" disabled={blocked > 0 || uncertain}>{original ? 'Criar rascunho de estorno' : 'Salvar rascunho'}</Button>
        <ActionLink secondary to={original ? entryUrl(original) : '/lancamentos'}>Voltar aos lançamentos</ActionLink>
      </div>
    </fieldset>
  </form>
}

function OpeningForm({ company, year, period }: { company: Company; year: FiscalYear; period: Period }) {
  const { http, invalidate } = useAccounting(company.id)
  const plan = usePlan(company.id)
  const [values, setValues] = useState<Record<string, { DEBITO: string; CREDITO: string }>>({})
  const [search, setSearch] = useState('')
  const lines: LineInput[] = []
  const invalidRows: Record<string, boolean> = {}
  for (const [contaId, value] of Object.entries(values)) {
    const row: LineInput[] = []
    for (const tipo of ['DEBITO', 'CREDITO'] as const) {
      const text = value[tipo].trim()
      if (!text || /^0+(,0{1,2})?$/.test(text)) continue
      try { row.push({ contaId, tipo, valor: readAmount(text) }) } catch { invalidRows[contaId] = true }
    }
    if (row.length > 1) invalidRows[contaId] = true
    lines.push(...row)
  }
  const [snapshot, setSnapshot] = useState<{ data: string; historico: string }>()
  const [dirty, setDirty] = useState(false)
  const [result, setResult] = useState<OpeningResult>()
  const [uncertain, setUncertain] = useState(false)
  const check = useOpeningEligibility(company.id, year.id, true)
  useDraftGuard(dirty && !result)
  if (result) return <Alert tone="success">Abertura registrada sob o número {result.numero}.{' '}
    <ActionLink to={entryUrl({ empresaId: company.id, id: result.lancamentoId })}>Consultar lançamento</ActionLink></Alert>
  if (check.isPending || plan.isPending) return <Loading />
  if (uncertain) return <Alert tone="warning">A abertura pode ainda estar em processamento. Consulte os lançamentos do exercício para verificar se foi registrada.{' '}
    <ActionLink to="/lancamentos">Consultar lançamentos</ActionLink></Alert>
  if (check.isError || plan.isError) return <ErrorState error={check.error ?? plan.error} retry={() => { void check.refetch(); void plan.refetch() }} />
  if (!check.data?.permitida) return <Alert>{check.data?.motivo} <ActionLink to="/lancamentos">Conferir abertura e estornos</ActionLink></Alert>

  const accounts = plan.data.contas
  return <>
    <Alert>Empresas sem saldos anteriores podem começar pelos lançamentos. Para quantidades e lotes, utilize o estoque inicial. Os saldos devem equilibrar sem contrapartida artificial.</Alert>
    <section className="card ledger-section opening-table">
      <h2>Contas e saldos</h2>
      <p>Empresa <strong>{company.razaoSocial}</strong> · Exercício {year.ano}</p>
      <Input label="Buscar conta por código ou nome" type="search" value={search} onChange={event => setSearch(event.target.value)} />
      <DataTable label="Balancete Inicial" headers={['Código', 'Descrição', 'Saldo devedor (R$)', 'Saldo credor (R$)']}>
        {accounts.filter(eligible).filter(account => `${account.codigo} ${account.descricao}`.toLocaleLowerCase('pt-BR').includes(search.toLocaleLowerCase('pt-BR'))).map(account => <tr key={account.id}>
          <th scope="row">{account.codigo}</th><td>{account.descricao}</td>
          {(['DEBITO', 'CREDITO'] as const).map(tipo => <td key={tipo}><Input
            label={`${tipo === 'DEBITO' ? 'Saldo devedor' : 'Saldo credor'} de ${account.codigo}`}
            inputMode="decimal" placeholder="0,00" value={values[account.id]?.[tipo] ?? ''}
            error={invalidRows[account.id] ? 'Use até duas casas decimais e apenas um saldo por conta.' : undefined}
            onChange={event => {
              setDirty(true)
              setValues(current => ({ ...current, [account.id]: { DEBITO: '', CREDITO: '', ...current[account.id], [tipo]: event.target.value } }))
            }} /></td>)}
        </tr>)}
      </DataTable>
      <BalanceSummary lines={lines} />
      <Button variant="secondary" onClick={() => { setValues({}); setDirty(false) }}>Limpar valores não confirmados</Button>
    </section>
    <form className="card form-card form" onChange={() => setDirty(true)} onSubmit={event => {
      event.preventDefault()
      const data = new FormData(event.currentTarget)
      if (openingReady(lines) && !Object.values(invalidRows).some(Boolean)) setSnapshot({ data: readField(data, 'data'), historico: readField(data, 'historico') })
    }}>
      <Input label="Data contábil" name="data" type="date" min={period.inicio} max={period.fim} defaultValue={period.inicio} required />
      <Input label="Histórico" name="historico" required />
      <div className="actions"><Button type="submit" disabled={!openingReady(lines) || Object.values(invalidRows).some(Boolean)}>Revisar abertura</Button>
        <ActionLink secondary to="/lancamentos">Voltar aos lançamentos</ActionLink></div>
    </form>
    {snapshot && <AccountingConfirm title="Registrar abertura" close={() => setSnapshot(undefined)} action={async () => {
      try {
        const saved = await http.request<OpeningResult>(yearPath(company.id, year.id) + '/saldos-iniciais', {
          method: 'POST', body: { ...snapshot, periodoId: period.id, saldos: lines },
        })
        setResult(saved)
      } catch (error) {
        if (!(error instanceof WriteOutcomeUnknown)) throw error
        setUncertain(true)
      }
      setDirty(false)
      setSnapshot(undefined)
      void invalidate()
    }}>
      <p><DateValue value={snapshot.data} /> · {snapshot.historico} · {lines.length} contas</p>
      <BalanceSummary lines={lines} />
    </AccountingConfirm>}
  </>
}
