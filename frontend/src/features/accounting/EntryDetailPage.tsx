import { useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { ActionLink, Alert, Button, DataTable, ErrorState, Loading, PageHeader, useCooldown } from '../../components/ui'
import { useCommand, readField } from '../../hooks/use-command'
import { localDate } from '../../lib/calendar'
import { ApiError, WriteOutcomeUnknown } from '../../lib/http'
import { formatMoney } from '../../lib/decimal'
import type { Company, Period } from '../../types/api'
import { companyKey, useCompanyContext, yearPath } from '../companies/context'
import { useSession } from '../auth/session'
import { AccountingConfirm, BalanceSummary, ContextRequired, DateValue, LineFields, readLine, useDraftGuard } from './Controls'
import { DraftForm } from './EntryForms'
import { entriesParent } from './EntriesPage'
import { accountLabel, cents, eligible, entryUrl, origins, statuses, totals } from './model'
import { useAccounting, usePlan } from './queries'
import type { Entry, EntryDetail, EntryLine } from './types'

export function EntryDetailPage({ reversal = false }: { reversal?: boolean }) {
  const { empresaId = '', id = '' } = useParams()
  const { company, companies, select } = useCompanyContext()
  if (companies.isPending) return <Loading />
  if (companies.isError) return <ErrorState error={companies.error} retry={() => void companies.refetch()} />
  if (company?.id !== empresaId) {
    const owner = companies.data?.find(item => item.id === empresaId)
    return <Alert>{owner ? <div className="form">
      <p>Este lançamento pertence a {owner.razaoSocial}.</p>
      <div><Button variant="secondary" onClick={() => select({ companyId: empresaId })}>Selecionar {owner.razaoSocial}</Button></div>
    </div> : 'Lançamento indisponível no contexto empresarial.'}</Alert>
  }
  return <EntryContent key={empresaId + '/' + id + '/' + reversal} company={company} id={id} reversal={reversal} />
}

function EntryContent({ company, id, reversal }: { company: Company; id: string; reversal: boolean }) {
  const { http, key, base, invalidate } = useAccounting(company.id)
  const cache = useQueryClient()
  const path = base + '/lancamentos/' + encodeURIComponent(id)
  const detail = useQuery({ queryKey: [...key, 'entry', id], queryFn: ({ signal }) => http.request<EntryDetail>(path, { signal }) })
  const plan = usePlan(company.id)
  const { year, period, years } = useCompanyContext()
  const { user } = useSession()
  const navigate = useNavigate()
  const lineCommand = useCommand()
  const [operation, setOperation] = useState<'confirm' | 'cancel' | EntryLine>()
  const [message, setMessage] = useState('')
  const [lineDirty, setLineDirty] = useState(false)
  const [lineVersion, setLineVersion] = useState(0)
  const [recovery, setRecovery] = useState<{ matches: (data: EntryDetail) => boolean; deleted?: boolean; line?: boolean }>()
  const entry = detail.data?.lancamento
  const entryYear = years.data?.find(item => item.id === entry?.exercicioId)
  const periods = useQuery({
    queryKey: [...companyKey(user!.usuarioId, company.id), 'years', entryYear?.id ?? '', 'periods'],
    enabled: !!entryYear,
    queryFn: ({ signal }) => http.request<Period[]>(yearPath(company.id, entryYear!.id) + '/periodos', { signal }),
  })
  const entryPeriod = periods.data?.find(item => item.id === entry?.periodoId)
  const canReverse = !!entry && company.ativa && entry.status === 'CONFIRMADO' &&
    (entry.origem === 'MANUAL' || (entry.origem === 'ABERTURA' && !!entryYear && !entryYear.exercicioOrigemId))

  async function recheck(attempt = recovery) {
    const response = await detail.refetch()
    if (!attempt) return
    if (attempt.deleted && response.error instanceof ApiError && response.error.status === 404) {
      await navigate('/lancamentos', { replace: true, state: { cancelled: true } })
      await invalidate(id)
      cache.removeQueries({ queryKey: [...key, 'entry', id], exact: true })
    } else if (response.isSuccess && attempt.matches(response.data)) {
      setRecovery(undefined)
      setMessage('A consulta encontrou o resultado da operação no servidor.')
      if (attempt.line) {
        setLineDirty(false)
        setLineVersion(version => version + 1)
      }
    }
  }

  if (detail.isPending || (reversal && years.isPending)) return <Loading />
  if (detail.isError) return <><PageHeader title="Lançamento" parent={entriesParent} />
    {recovery && <Alert tone="warning">O resultado da última operação ainda é desconhecido.</Alert>}
    <ErrorState error={detail.error} retry={() => void recheck()} /></>
  if (!entry) return <ContextRequired />

  if (reversal) return <>
    <PageHeader title="Novo estorno" parent={entriesParent} description="Escolha o exercício e a competência de destino no contexto contábil." />
    <section className="card account-card"><h2>Lançamento original</h2>
      <p><Link to={entryUrl(entry)}>Nº {entry.numero ?? '—'}</Link> · <DateValue value={entry.data} /></p><p>{entry.historico}</p>
    </section>
    {canReverse && year?.status === 'ABERTO' && period?.status === 'ABERTO'
      ? <DraftForm key={period.id} company={company} year={year} period={period} original={entry} />
      : <Alert>{canReverse ? 'Selecione um exercício aberto e uma competência aberta para o estorno.' : 'O lançamento não está disponível para estorno neste fluxo.'}</Alert>}
  </>

  const lines = detail.data.partidas
  const draft = entry.status === 'RASCUNHO'
  const manual = entry.origem === 'MANUAL'
  const reversalDraft = draft && entry.origem === 'ESTORNO'
  const editable = company.ativa && draft && manual
  const commands = company.ativa && draft && (manual || reversalDraft)
  const calendarOpen = entryYear?.status === 'ABERTO' && entryPeriod?.status === 'ABERTO'
  const eligibleLines = !!plan.data && !plan.isError && lines.every(line => plan.data.contas.some(account => account.id === line.contaId && eligible(account)))
  const balanced = totals(lines).balanced
  const commandBase = reversalDraft ? base + '/estornos/' + id : path

  return <>
    <PageHeader title={entry.numero ? 'Lançamento nº ' + entry.numero : reversalDraft ? 'Rascunho de estorno' : 'Rascunho de lançamento'}
      parent={entriesParent}
      action={canReverse ? <ActionLink to={entryUrl(entry) + '/estornar'}>Criar estorno</ActionLink> : undefined} />
    {message && <Alert tone="success">{message}</Alert>}
    {recovery && <Alert tone="warning">O servidor ainda pode estar processando a operação. Atualize a consulta antes de continuar. Uma consulta sem alteração ainda não confirma que houve falha.</Alert>}
    {!company.ativa && <Alert tone="warning">Empresa arquivada. O lançamento está disponível para consulta.</Alert>}
    <section className="card account-card">
      <h2>Dados do lançamento</h2>
      <dl className="facts">
        <div><dt>Empresa</dt><dd>{company.razaoSocial}</dd></div>
        <div><dt>Data contábil</dt><dd><DateValue value={entry.data} /></dd></div>
        <div><dt>Origem</dt><dd>{origins[entry.origem]}</dd></div>
        <div><dt>Situação</dt><dd>{statuses[entry.status]}</dd></div>
      </dl>
      <p className="ledger-history">{entry.historico}</p>
      {entry.estornoDeId && <p><Link to={entryUrl({ ...entry, id: entry.estornoDeId })}>Consultar lançamento original</Link></p>}
      {reversalDraft && <p>O servidor gera as partidas invertidas. O original permanece confirmado até a confirmação deste estorno.</p>}
    </section>
    <section className="card ledger-section">
      <h2>Partidas {draft ? 'salvas' : 'escrituradas'}</h2>
      {lines.length === 0 ? <p>Nenhuma partida salva.</p> :
        <DataTable label="Partidas do lançamento" headers={['Conta', 'Histórico', 'Débito', 'Crédito', ...(editable ? ['Ação'] : [])]}>
          {lines.map(line => {
            const account = plan.data?.contas.find(item => item.id === line.contaId)
            return <tr key={line.id}>
              <th scope="row">{account ? accountLabel(account) : line.contaId}</th>
              <td className="ledger-history">{line.historico ?? '—'}</td>
              <td className="money">{line.tipo === 'DEBITO' ? formatMoney(line.valor) : '—'}</td>
              <td className="money">{line.tipo === 'CREDITO' ? formatMoney(line.valor) : '—'}</td>
              {editable && <td><Button variant="secondary" aria-label={`Remover partida de ${account?.descricao ?? 'conta'}`} disabled={lineCommand.pending || !!recovery} onClick={() => setOperation(line)}>Remover</Button></td>}
            </tr>
          })}
        </DataTable>}
      <BalanceSummary lines={lines} />
      {commands && <div className="actions">
        <Button disabled={!calendarOpen || !eligibleLines || !balanced || detail.isFetching || lineCommand.pending || lineDirty || !!recovery}
          onClick={() => setOperation('confirm')}>{reversalDraft ? 'Confirmar estorno' : 'Confirmar lançamento'}</Button>
        <Button variant="secondary" disabled={lineCommand.pending || lineDirty || !!recovery} onClick={() => setOperation('cancel')}>{reversalDraft ? 'Cancelar estorno' : 'Cancelar rascunho'}</Button>
        <Button variant="secondary" disabled={detail.isFetching} onClick={() => void recheck()}>Atualizar consulta</Button>
      </div>}
      {commands && !calendarOpen && <p className="hint">A confirmação exige exercício e competência abertos na data {localDate(entry.data)}.</p>}
      {commands && periods.isError && <ErrorState error={periods.error} retry={() => void periods.refetch()} />}
      {commands && plan.isError && <ErrorState error={plan.error} retry={() => void plan.refetch()} />}
    </section>
    {editable && plan.data && !plan.isError && <LineForm key={lineVersion} command={lineCommand} accounts={plan.data.contas}
      dirty={lineDirty} setDirty={setLineDirty} locked={!!recovery} send={async (line, historico) => {
        const previous = new Set(lines.map(item => item.id))
        try {
          await http.request<EntryLine>(path + '/partidas', { method: 'POST', body: { ...line, historico } })
          await invalidate()
          return true
        } catch (error) {
          if (!(error instanceof WriteOutcomeUnknown)) throw error
          const attempt = { line: true, matches: (data: EntryDetail) => data.partidas.some(item =>
            !previous.has(item.id) && item.contaId === line.contaId && item.tipo === line.tipo
            && cents(item.valor) === cents(line.valor) && item.historico === historico) }
          setRecovery(attempt)
          await recheck(attempt)
          return false
        }
      }} />}
    {operation && <AccountingConfirm
      title={operation === 'confirm' ? reversalDraft ? 'Confirmar estorno' : 'Confirmar lançamento' : operation === 'cancel' ? reversalDraft ? 'Cancelar estorno' : 'Cancelar rascunho' : 'Remover partida'}
      close={() => setOperation(undefined)} destructive={operation !== 'confirm'} action={async () => {
        setMessage('')
        let cancelled = false
        try {
          if (operation === 'confirm') {
            const saved = await http.request<Entry>(commandBase + '/confirmacao', { method: 'POST' })
            setMessage('Lançamento confirmado sob o número ' + saved.numero + '.')
          } else {
            await http.request<void>(operation === 'cancel' ? commandBase : path + '/partidas/' + operation.id, { method: 'DELETE' })
            if (operation === 'cancel') {
              cancelled = true
              await navigate('/lancamentos', { replace: true, state: { cancelled: true } })
            }
          }
          setOperation(undefined)
        } catch (error) {
          if (!(error instanceof WriteOutcomeUnknown)) throw error
          const attempt = {
            deleted: operation === 'cancel',
            matches: (data: EntryDetail) => operation === 'confirm' ? data.lancamento.status !== 'RASCUNHO'
              : typeof operation === 'object' && !data.partidas.some(line => line.id === operation.id),
          }
          setRecovery(attempt)
          setOperation(undefined)
          await recheck(attempt)
        } finally {
          await invalidate(operation === 'cancel' ? id : undefined)
          if (cancelled) cache.removeQueries({ queryKey: [...key, 'entry', id], exact: true })
        }
      }}>
      <p>{operation === 'confirm' ? 'As partidas serão escrituradas e o servidor atribuirá o número do lançamento.' :
        operation === 'cancel' ? reversalDraft ? 'O rascunho será excluído e a reserva do original será liberada.' :
          'O rascunho e suas partidas serão excluídos. Nenhum saldo será alterado.' :
          'Somente esta partida será removida. O rascunho continuará salvo.'}</p>
    </AccountingConfirm>}
  </>
}

function LineForm({ accounts, send, command, dirty, setDirty, locked }: {
  command: ReturnType<typeof useCommand>
  accounts: Parameters<typeof eligible>[0][]
  send: (line: ReturnType<typeof readLine>, historico: string | null) => Promise<boolean>
  dirty: boolean
  setDirty: (dirty: boolean) => void
  locked: boolean
}) {
  const blocked = useCooldown(command.retryAt)
  const [version, update] = useState(0)
  useDraftGuard(dirty, command.pending)
  return <section className="card form-card">
    <h2>Incluir partida</h2>
    <p className="hint">Cada partida é salva separadamente. Confira as partidas salvas antes de repetir um envio interrompido.</p>
    {command.error != null && <ErrorState error={command.error} />}
    <form key={version} className="form" aria-busy={command.pending} onChange={() => setDirty(true)} onSubmit={event => void command.run(event, async data => {
      if (locked) return
      if (await send(readLine(data), readField(data, 'historico').trim() || null)) {
        update(current => current + 1)
        setDirty(false)
      }
    })}>
      <fieldset className="form clean-fieldset" disabled={command.pending || locked}>
        <LineFields accounts={accounts.filter(eligible)} fields={command.fields} history />
        <div className="actions"><Button type="submit" disabled={blocked > 0}>{command.pending ? 'Salvando…' : 'Salvar partida'}</Button>
          {dirty && <Button variant="secondary" onClick={() => { update(current => current + 1); setDirty(false) }}>Descartar edição da partida</Button>}</div>
      </fieldset>
    </form>
  </section>
}
