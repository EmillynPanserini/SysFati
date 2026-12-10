import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link, useLocation } from 'react-router'
import { ActionLink, Alert, Button, DataTable, EmptyState, ErrorState, Loading, PageHeader, Pagination, Select } from '../../components/ui'
import { readField } from '../../hooks/use-command'
import type { FiscalYear, Page, Period } from '../../types/api'
import { monthName } from '../../lib/calendar'
import { useCompanyContext } from '../companies/context'
import { ContextRequired, DateRange, DateValue } from './Controls'
import { entryUrl, origins, params, statuses } from './model'
import { useAccounting, useOpeningEligibility } from './queries'
import type { Entry } from './types'
import { useNewEntry } from './entry-context'

const entryTitle = 'Lançamentos'
export const entriesParent = { to: '/lancamentos', label: entryTitle }

export function EntriesPage() {
  const openEntry = useNewEntry()
  const location = useLocation()
  const { company, year, period, periods, years } = useCompanyContext()
  const firstYear = !!year && !!years.data && !years.data.some(item => item.ano < year.ano)
  const canWrite = company?.ativa === true && year?.status === 'ABERTO' && period?.status === 'ABERTO'
  const opening = useOpeningEligibility(company?.id ?? '', year?.id ?? '', canWrite && firstYear)
  return <>
    <PageHeader title={entryTitle} description="Consulte rascunhos, movimentos escriturados e estornos."
      action={canWrite ? <div className="actions">{firstYear && opening.data?.permitida && <ActionLink secondary to="/saldos-iniciais">Balancete Inicial</ActionLink>}
        <Button onClick={openEntry}>Novo lançamento</Button></div> : undefined} />
    {location.state?.cancelled && <Alert tone="success">Rascunho cancelado.</Alert>}
    {company && year ? <EntryList key={company.id + '/' + year.id + '/' + (period?.id ?? '')}
      companyId={company.id} year={year} periods={periods.data ?? []} initialPeriod={period?.id} /> : <ContextRequired year />}
  </>
}

function EntryList({ companyId, year, periods, initialPeriod }: {
  companyId: string; year: FiscalYear; periods: Period[]; initialPeriod?: string
}) {
  const { http, key, base } = useAccounting(companyId)
  const [filters, setFilters] = useState({ periodoId: initialPeriod ?? '', status: '', inicio: '', fim: '' })
  const [page, setPage] = useState(0)
  const [error, setError] = useState('')
  const path = base + '/lancamentos' + params({ ...filters, exercicioId: year.id, pagina: String(page), tamanho: '15' })
  const result = useQuery({ queryKey: [...key, 'entries', year.id, filters, page], queryFn: ({ signal }) => http.request<Page<Entry>>(path, { signal }) })
  return <>
    <form className="card account-filters" onSubmit={event => {
      event.preventDefault()
      const data = new FormData(event.currentTarget)
      const inicio = readField(data, 'inicio')
      const fim = readField(data, 'fim')
      if (inicio > fim) { setError('A data inicial deve ser anterior ou igual à final.'); return }
      setError('')
      setFilters({ inicio, fim, periodoId: readField(data, 'periodoId'), status: readField(data, 'status') })
      setPage(0)
    }}>
      <div className="account-two">
        <Select label="Competência do filtro" name="periodoId" defaultValue={initialPeriod ?? ''}>
          <option value="">Todas as competências</option>
          {periods.map(period => <option key={period.id} value={period.id}>{monthName(period.mes)}</option>)}
        </Select>
        <Select label="Situação do lançamento" name="status">
          <option value="">Todas as situações</option>
          {Object.entries(statuses).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
        </Select>
      </div>
      <DateRange min={year.inicio} max={year.fim} />
      {error && <Alert tone="error">{error}</Alert>}
      <div><Button type="submit" variant="secondary">Aplicar filtros</Button></div>
    </form>
    {result.isPending && <Loading label="Carregando lançamentos…" />}
    {result.isError && <ErrorState error={result.error} retry={() => void result.refetch()} />}
    {result.data && <>
      {result.data.itens.length === 0 ? <EmptyState title="Nenhum lançamento no recorte" /> :
        <DataTable label="Lançamentos do recorte" headers={['Número', 'Data', 'Histórico', 'Origem', 'Situação']}>
          {result.data.itens.map(entry => <tr key={entry.id}>
            <td>{entry.numero ?? '—'}</td><td><DateValue value={entry.data} /></td>
            <th scope="row"><Link to={entryUrl(entry)}>{entry.historico}</Link>
              {entry.estornoDeId && <small><Link to={entryUrl({ ...entry, id: entry.estornoDeId })}>Lançamento original</Link></small>}</th>
            <td>{origins[entry.origem]}</td><td>{statuses[entry.status]}</td>
          </tr>)}
        </DataTable>}
      {(page > 0 || result.data.temProxima) && <Pagination page={page} next={result.data.temProxima} onChange={setPage} />}
    </>}
  </>
}
