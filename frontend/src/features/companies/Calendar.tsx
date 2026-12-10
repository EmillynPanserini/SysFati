import { useId, useState } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { useNavigate } from 'react-router'
import { CalendarDays, ChevronDown } from 'lucide-react'
import { ActionLink, Alert, Button, Dialog, ErrorState, Input, Loading, Select, useCooldown } from '../../components/ui'
import { useCommand, readField } from '../../hooks/use-command'
import { monthName } from '../../lib/calendar'
import type { FiscalYear, Period } from '../../types/api'
import { useSession } from '../auth/session'
import { companyKey, companyPath, useCompanyContext, yearPath } from './context'

export function ContextPicker() {
  const navigate = useNavigate()
  const { companies, company, years, year, periods, period, select } = useCompanyContext()
  const [expanded, setExpanded] = useState(false)
  const fieldsId = useId()
  return <section className="context-panel" aria-label="Contexto contábil" data-expanded={expanded}>
    <div className="context-title">
      <CalendarDays size={17} aria-hidden /><h2>Contexto contábil</h2>
      <Button className="context-toggle" variant="secondary" aria-controls={fieldsId} aria-expanded={expanded}
        onClick={() => setExpanded(!expanded)}>
        {expanded ? 'Recolher' : 'Alterar contexto'} <ChevronDown size={16} aria-hidden />
      </Button>
    </div>
    <dl className="context-summary">
      <div><dt>Empresa</dt><dd>{company ? company.razaoSocial + (company.ativa ? '' : ' · Arquivada') : companies.isPending ? 'Carregando…' : 'Sem empresa selecionada'}</dd></div>
      <div><dt>Exercício</dt><dd>{year ? `${year.ano} · ${year.status === 'ABERTO' ? 'Aberto' : 'Encerrado'}` : company && years.isPending ? 'Carregando…' : 'Sem exercício'}</dd></div>
      <div><dt>Competência</dt><dd>{period ? `${monthName(period.mes)} · ${period.status === 'ABERTO' ? 'Aberta' : 'Encerrada'}` : year && periods.isPending ? 'Carregando…' : 'Sem competência'}</dd></div>
    </dl>
    <div className="context-fields" id={fieldsId}>
      <Select label="Empresa" value={company?.id ?? ''} disabled={!company} onChange={event => { select({ companyId: event.target.value }); navigate('/relatorios?tipo=diario') }}>
        {!company && <option value="">{companies.isPending ? 'Carregando empresas…' : 'Nenhuma empresa selecionada'}</option>}
        {companies.data?.map(item => <option key={item.id} value={item.id}>{item.razaoSocial}{item.ativa ? '' : ' · Arquivada'}</option>)}
      </Select>
      <Select label="Exercício" value={year?.id ?? ''} disabled={!year} onChange={event => select({ companyId: company?.id, yearId: event.target.value })}>
        {!year && <option value="">{company && years.isPending ? 'Carregando…' : '—'}</option>}
        {years.data?.map(item => <option key={item.id} value={item.id}>{item.ano} · {item.status === 'ABERTO' ? 'Aberto' : 'Encerrado'}</option>)}
      </Select>
      <Select label="Competência" value={period?.id ?? ''} disabled={!period} onChange={event => select({ companyId: company?.id, yearId: year?.id, periodId: event.target.value })}>
        {!period && <option value="">{year && periods.isPending ? 'Carregando…' : '—'}</option>}
        {periods.data?.map(item => <option key={item.id} value={item.id}>{monthName(item.mes)} · {item.status === 'ABERTO' ? 'Aberta' : 'Encerrada'}</option>)}
      </Select>
    </div>
    {companies.isPending && <Loading label="Carregando contexto…" />}
    {companies.isError && <ErrorState error={companies.error} retry={() => void companies.refetch()} />}
    {years.isError && <ErrorState error={years.error} retry={() => void years.refetch()} />}
    {periods.isError && <ErrorState error={periods.error} retry={() => void periods.refetch()} />}
    {company?.ativa && <div className="actions"><ActionLink secondary to="/fechamento">Fechamento e continuidade</ActionLink><CalendarActions /></div>}
    {year && !year.exercicioOrigemId && years.data?.some(y => y.ano < year.ano) &&
      <Alert tone="warning">Este exercício depende da continuidade anterior. Se não houver fatos ou pendências, ela será concluída automaticamente; caso contrário, use Fechamento e continuidade.</Alert>}
  </section>
}

export function CalendarActions() {
  const { company, years, year, periods } = useCompanyContext()
  const last = years.data?.at(-1)
  const canCreateNext = !!last && last.ano < 9999 && last.status === 'ABERTO'
    && (years.data?.length === 1 || last.exercicioOrigemId !== null)
  const hasEarlierYear = !!year && !!years.data?.some(item => item.ano < year.ano)
  const firstMonth = hasEarlierYear ? 1 : periods.data?.[0]?.mes
  const needsPeriods = year?.status === 'ABERTO' && periods.data
    && periods.data.length < (firstMonth ? 13 - firstMonth : 12)
  if (!company?.ativa || !years.data || years.isError || periods.isError) return null
  return <CalendarCommands key={company.id + '/' + (year?.id ?? '')}
    initial={years.data.length === 0} nextYear={canCreateNext ? last.ano + 1 : undefined}
    fill={!!needsPeriods} firstMonth={firstMonth} />
}

function CalendarCommands({ initial, nextYear, fill, firstMonth }: { initial: boolean; nextYear?: number; fill: boolean; firstMonth?: number }) {
  const navigate = useNavigate()
  const { user, http } = useSession()
  const { company, year, select } = useCompanyContext()
  const cache = useQueryClient()
  const [operation, setOperation] = useState<'initial' | 'next' | 'fill'>()
  const [notice, setNotice] = useState('')
  if (!company || (!initial && !nextYear && !fill && !notice)) return null
  const companyId = company.id
  return <section className="card account-card">
    <h2>Calendário contábil</h2>
    {notice && <Alert tone="success">{notice}</Alert>}
    <div className="actions">
      {initial && <Button variant="secondary" onClick={() => setOperation('initial')}>Criar exercício inicial</Button>}
      {nextYear && <Button variant="secondary" onClick={() => setOperation('next')}>Criar exercício de {nextYear}</Button>}
      {fill && <Button variant="secondary" onClick={() => setOperation('fill')}>Completar competências</Button>}
    </div>
    {operation && <CalendarDialog operation={operation} nextYear={nextYear} year={year} firstMonth={firstMonth}
      close={() => setOperation(undefined)} save={async inicioEscrituracao => {
        const userId = user!.usuarioId
        const base = companyPath(companyId) + '/exercicios'
        let saved: FiscalYear | undefined
        if (operation === 'fill' && year) {
          await http.request<Period[]>(yearPath(companyId, year.id) + '/periodos', { method: 'POST', body: { inicioEscrituracao } })
        } else {
          saved = await http.request<FiscalYear>(base + (operation === 'initial' ? '/inicial' : ''), {
            method: 'POST', body: operation === 'initial' ? { inicioEscrituracao } : { ano: nextYear },
          })
        }
        await cache.invalidateQueries({ queryKey: [...companyKey(userId, companyId), 'years'] })
        setOperation(undefined)
        setNotice(saved ? `Exercício de ${saved.ano} criado.` : 'Competências atualizadas.')
        if (saved) { select({ companyId, yearId: saved.id }); navigate('/relatorios?tipo=diario') }
      }} />}
  </section>
}

function CalendarDialog({ operation, nextYear, year, firstMonth, close, save }: {
  operation: 'initial' | 'next' | 'fill'; nextYear?: number; year?: FiscalYear; firstMonth?: number
  close: () => void; save: (start: string) => Promise<void>
}) {
  const command = useCommand()
  const blocked = useCooldown(command.retryAt)
  const title = operation === 'next' ? `Criar exercício de ${nextYear}`
    : operation === 'initial' ? 'Criar exercício inicial' : 'Completar competências'
  const knownStart = operation === 'fill' && year
    ? firstMonth ? `${year.ano}-${String(firstMonth).padStart(2, '0')}` : undefined
    : undefined
  return <Dialog title={title} onClose={close} busy={command.pending}>
    <p>{operation === 'next' ? 'O SysFati cria as competências de janeiro a dezembro do novo exercício.'
      : 'As competências serão preenchidas do início da escrituração até dezembro. Os períodos existentes serão preservados.'}</p>
    {operation === 'next' && <Alert>Se o exercício anterior estiver vazio e sem pendências, a continuidade será automática e auditada. Se houver movimentação ou rascunhos, será necessário concluir o fechamento antes de escriturar no novo ano.</Alert>}
    {command.error != null && <ErrorState error={command.error} />}
    <form className="form" onSubmit={event => void command.run(event, values => save(knownStart ?? readField(values, 'inicioEscrituracao')))}>
      {operation !== 'next' && !knownStart && <Input label="Início da escrituração" name="inicioEscrituracao" type="month"
        min={year ? `${year.ano}-01` : '1900-01'} max={year ? `${year.ano}-12` : '9999-12'} required error={command.fields.inicioEscrituracao} />}
      {knownStart && year && <p>Início da escrituração <strong>{monthName(Number(knownStart.slice(-2)))} de {year.ano}</strong></p>}
      <div className="actions"><Button variant="secondary" onClick={close} disabled={command.pending}>Cancelar</Button>
        <Button type="submit" disabled={command.pending || blocked > 0}>{command.pending ? 'Salvando…' : 'Confirmar'}</Button></div>
    </form>
  </Dialog>
}
