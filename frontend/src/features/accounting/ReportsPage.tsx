import { useState } from 'react'
import { useLocation, useSearchParams } from 'react-router'
import { useQuery } from '@tanstack/react-query'
import { Download } from 'lucide-react'
import { Alert, Button, ErrorState, Input, Loading, PageHeader, useCooldown } from '../../components/ui'
import { readField, useCommand } from '../../hooks/use-command'
import { savePdf, readPdf } from '../../lib/pdf'
import type { FiscalYear, Period } from '../../types/api'
import { useCompanyContext, yearPath } from '../companies/context'
import { AccountPicker, ContextRequired, DateRange, DateValue } from './Controls'
import { params } from './model'
import { useAccounting, usePlan } from './queries'
import { BalanceteView, BalancoView, DiarioView, DreView, RazaoView } from './ReportViews'
import type { Reports } from './report-types'
import { DfcView } from './DfcView'
import { saveExcel, type ExcelFile } from '../../lib/excel'

const labels = { diario: 'Livro Diário', razao: 'Livro Razão', balancete: 'Balancete', bp: 'Balanço Patrimonial',
  dre: 'DRE', dfc: 'DFC * Método Direto', historico: 'Histórico dos lançamentos' }
type ReportKind = keyof typeof labels
const descriptions: Record<ReportKind, string> = {
  diario: 'Registro cronológico das operações, com suas contas de débito e crédito.',
  razao: 'Movimentação de cada conta, com saldo anterior, saldo acumulado e saldo final.',
  balancete: 'Saldos e movimentações das contas para conferência do equilíbrio contábil.',
  bp: 'Posição do Ativo, Passivo e Patrimônio Líquido na data selecionada.',
  dre: 'Receitas, custos, despesas e resultado do período.',
  dfc: 'Entradas e saídas de caixa por atividade, conciliadas com o saldo final.',
  historico: 'Histórico dos lançamentos no período selecionado.',
}
type Filters = { inicio: string; fim: string; contaId?: string } | { dataBase: string }

export function ReportsPage() {
  const { state } = useLocation()
  const { company, year, period } = useCompanyContext()
  const [search] = useSearchParams()
  const requested = search.get('tipo') ?? 'diario'
  const initialKind: ReportKind = Object.hasOwn(labels, requested) ? requested as ReportKind : 'diario'
  return <>
    <PageHeader title={labels[initialKind]} description={descriptions[initialKind]} />
    {state?.notice && <Alert tone="success">{state.notice}</Alert>}
    {company && year ? <ReportContent key={company.id + '/' + year.id + '/' + (period?.id ?? '') + '/' + initialKind + '/' + search.toString()}
      company={company.id} year={year} period={period} initialKind={initialKind} /> : <ContextRequired year />}
  </>
}

function ReportContent({ company, year, period, initialKind }: { company: string; year: FiscalYear; period?: Period; initialKind: ReportKind }) {
  const kind = initialKind
  const [search] = useSearchParams()
  const start = search.get('inicio')
  const end = search.get('fim')
  const from = start && start >= year.inicio && start <= year.fim ? start : period?.inicio ?? year.inicio
  const until = end && end >= year.inicio && end <= year.fim ? end : period?.fim ?? year.fim
  const [issued, issue] = useState<Filters | undefined>(() => kind === 'razao' ? undefined : kind === 'bp' ? { dataBase: until } : { inicio: from, fim: until })
  const [error, setError] = useState('')
  const path = yearPath(company, year.id) + '/relatorios/' + kind
  const plan = usePlan(kind === 'razao' ? company : '')
  return <div className="report-content">
    <form key={kind} className="card account-filters" onSubmit={event => event.preventDefault()} onChange={event => {
      const data = new FormData(event.currentTarget)
      if (!event.currentTarget.checkValidity()) { issue(undefined); setError('Confira as datas e a conta. A exportação ficará disponível com filtros válidos.'); return }
      if (kind === 'bp') { setError(''); issue({ dataBase: readField(data, 'dataBase') }); return }
      const inicio = readField(data, 'inicio')
      const fim = readField(data, 'fim')
      if (inicio > fim) { issue(undefined); setError('A data inicial deve ser anterior ou igual à final.'); return }
      setError('')
      issue({ inicio, fim, contaId: readField(data, 'contaId') })
    }}>
      {kind === 'bp' ? <Input label="Data-base" name="dataBase" type="date" min={year.inicio} max={year.fim} defaultValue={until} required />
        : <DateRange min={year.inicio} max={year.fim} from={from} until={until} />}
      {kind === 'razao' && plan.isPending && <Loading label="Carregando contas do Razão…" />}
      {kind === 'razao' && plan.isError && <ErrorState error={plan.error} retry={() => void plan.refetch()} />}
      {kind === 'razao' && plan.data && <AccountPicker accounts={plan.data.contas.filter(account => account.tipo === 'ANALITICA')} />}
      {kind === 'razao' && !issued && !error && <p>Selecione a conta para consultar o Razão.</p>}
      {kind === 'historico' && <Alert>O Histórico PDF inclui rascunhos persistidos do recorte. O Diário contém a escrituração efetiva. Rascunhos cancelados não constam no Histórico.</Alert>}
      {error && <Alert tone="error">{error}</Alert>}
    </form>
    {issued && <ReportResult key={path + params(issued)} company={company} kind={kind} path={path} filters={issued} />}
  </div>
}

function ReportResult({ company, kind, path, filters }: { company: string; kind: ReportKind; path: string; filters: Filters }) {
  const { key, http } = useAccounting(company)
  const query = params(filters)
  // Os filtros fazem parte da chave: cada combinação é uma consulta própria e carrega sozinha (sem botão).
  // O `signal` cancela a requisição anterior ao mudar filtros ou empresa, e o cache por chave impede que uma
  // resposta tardia substitua a atual. Exportações PDF/Excel devem usar os mesmos `filters` exibidos.
  const report = useQuery({
    queryKey: [...key, 'report', path, filters], enabled: kind !== 'historico',
    queryFn: async ({ signal }) => {
      const url = path + query
      switch (kind) {
        case 'diario': return { kind, data: await http.request<Reports['diario']>(url, { signal }) }
        case 'razao': return { kind, data: await http.request<Reports['razao']>(url, { signal }) }
        case 'balancete': return { kind, data: await http.request<Reports['balancete']>(url, { signal }) }
        case 'bp': return { kind, data: await http.request<Reports['bp']>(url, { signal }) }
        case 'dre': return { kind, data: await http.request<Reports['dre']>(url, { signal }) }
        case 'dfc': return { kind, data: await http.request<Reports['dfc']>(url, { signal }) }
        default: throw new Error('O Histórico é emitido em PDF.')
      }
    },
  })
  const data = report.data
  return <>
    <section className="report-toolbar" aria-label="Exportação do relatório">
      <p>{'dataBase' in filters ? <>Data-base <DateValue value={filters.dataBase} /></> :
        <>Recorte de <DateValue value={filters.inicio} /> a <DateValue value={filters.fim} /></>}
        {data?.kind === 'razao' && ('contas' in data.data ? ' · Integral' : ' · ' + data.data.conta.codigo + ' · ' + data.data.conta.nome)}</p>
      <div className="actions">
        {kind !== 'historico' && <Button variant="secondary" disabled={report.isFetching} onClick={() => void report.refetch()}>Atualizar relatório</Button>}
        {(kind === 'historico' || (report.isSuccess && !report.isFetching && (data?.kind !== 'dfc' || data.data.reconciliado))) && <PdfButton company={company} path={path + '/pdf' + query} />}
        {report.isSuccess && !report.isFetching && kind !== 'historico' && (data?.kind !== 'dfc' || data.data.reconciliado) && <ExcelButton company={company} path={path + '/excel' + query} />}
      </div>
    </section>
    {kind !== 'historico' && report.isPending && <Loading label="Consultando relatório…" />}
    {report.isError && <ErrorState error={report.error} retry={() => void report.refetch()} />}
    {data?.kind === 'diario' && <DiarioView report={data.data} company={company} />}
    {data?.kind === 'razao' && <RazaoView report={data.data} company={company} />}
    {data?.kind === 'balancete' && <BalanceteView report={data.data} />}
    {data?.kind === 'bp' && <BalancoView report={data.data} />}
    {data?.kind === 'dre' && <DreView report={data.data} />}
    {data?.kind === 'dfc' && <DfcView report={data.data} company={company} />}
  </>
}

function ExcelButton({ company, path }: { company: string; path: string }) {
  const { http } = useAccounting(company)
  const command = useCommand()
  const blocked = useCooldown(command.retryAt)
  return <form onSubmit={event => void command.run(event, async () => saveExcel(await http.request<ExcelFile>(path)))}>
    <Button type="submit" variant="secondary" disabled={command.pending || blocked > 0}>Exportar Excel</Button>
    {command.error != null && <ErrorState error={command.error} />}
  </form>
}

function PdfButton({ company, path }: { company: string; path: string }) {
  const { http } = useAccounting(company)
  const command = useCommand()
  const blocked = useCooldown(command.retryAt)
  return <form aria-busy={command.pending} onSubmit={event => void command.run(event, async () => {
    const pdf = await http.request<Awaited<ReturnType<typeof readPdf>>>(path, { binary: true })
    savePdf(pdf)
  })}>
    <Button type="submit" disabled={command.pending || blocked > 0}>
      <Download size={17} aria-hidden /> {command.pending ? 'Gerando PDF…' : 'Baixar PDF'}
    </Button>
    {command.error != null && <ErrorState error={command.error} />}
  </form>
}
