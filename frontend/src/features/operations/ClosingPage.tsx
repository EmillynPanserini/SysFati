import { useState } from 'react'
import { useNavigate } from 'react-router'
import { BalanceteView, DreView } from '../accounting/ReportViews'
import type { Balancete, Dre } from '../accounting/report-types'
import { ActionLink, Alert, Button, DataTable, EmptyState, Input, PageHeader, Select } from '../../components/ui'
import { readField } from '../../hooks/use-command'
import { monthName } from '../../lib/calendar'
import { ContextRequired, DateValue } from '../accounting/Controls'
import { enumLabel, params } from '../accounting/model'
import { yearPath } from '../companies/context'
import { MoneyValue, OperationForm, QueryContent, useOperationalApi, useOperationalContext, useOperationalRead } from './shared'
import { closingErrorMessage, diagnostics } from './reconciliation'
import type { Reconciliation } from './types'

export function ClosingPage() {
  const { company, year, scope } = useOperationalContext()
  return <>
    <PageHeader title="Fechamento" description="Confira os controles auxiliares e encerre competências ou exercícios após revisar as pendências." />
    {company && year ? <ClosingScope key={scope} /> : <ContextRequired year />}
  </>
}

function ClosingScope() {
  const { companyId, company, active, year, period, years, open, select } = useOperationalContext()
  const { http, refresh } = useOperationalApi(companyId)
  const [baseDate, setBaseDate] = useState('')
  const navigate = useNavigate()
  const [annual, setAnnual] = useState<{ exercicioDestinoId: string }>()
  const [monthly, setMonthly] = useState<string>()
  const path = '/exercicios/' + (year?.id ?? '')
  const conference = useOperationalRead<{ balancete: Balancete; dre: Dre; pendencias: string[] }>(companyId, path + '/fechamento', active)
  const reconciliation = useOperationalRead<Reconciliation>(companyId, path + '/conciliacao' + params({ dataBase: baseDate }), !!baseDate && active)
  if (!year) return <ContextRequired year />
  if (!active) return <Alert tone="warning">O fechamento e a conciliação operacional exigem empresa ativa. Consulte os relatórios históricos.</Alert>
  const url = yearPath(companyId, year.id)
  const successor = years.data?.find(item => item.id === annual?.exercicioDestinoId)
  return <>
    <section className="card form-card">
      <h2>Conciliação operacional</h2>
      <form className="form" onSubmit={event => {
        event.preventDefault()
        const date = readField(new FormData(event.currentTarget), 'dataBase')
        if (date === baseDate) void reconciliation.refetch()
        else setBaseDate(date)
      }}>
        <Input name="dataBase" label="Data-base da conciliação" type="date" min={year.inicio} max={year.fim}
          defaultValue={period?.fim ?? year.fim} required />
        <div><Button variant="secondary" type="submit">Consultar conciliação</Button></div>
      </form>
    </section>
    <section className="card ledger-section">
      <h2>Situação do exercício</h2>
      <p>{company?.razaoSocial} · {year.ano} · {enumLabel(year.status)}</p>
      <p>{period ? `${monthName(period.mes)} · ${enumLabel(period.status)}` : 'Nenhuma competência selecionada'}</p>
      <p className="hint">Encerrar competência fecha apenas o mês selecionado. O fechamento do exercício, que encerra as competências abertas e transfere os saldos em uma única operação, é confirmado na conferência abaixo.</p>
      {monthly && <Alert tone="success">Competência encerrada em <DateValue value={monthly} />.</Alert>}
      {open && period?.mes === 12 && <Alert tone="info">Dezembro é encerrado junto com o exercício.</Alert>}
      {year.status === 'ABERTO' && <div className="actions">
        {open && period && period.mes !== 12 && <OperationForm compact title="Encerrar competência" errorMessage={closingErrorMessage}
          confirm={`Encerrar ${monthName(period.mes)} de ${year.ano} em ${company?.razaoSocial}? O período ficará indisponível para novas escriturações.`}
          submit={async () => {
            select({ companyId, yearId: year.id, periodId: period.id })
            const saved = await http.request<{ periodoId: string; dataFinal: string }>(url + '/periodos/' + period.id + '/encerramento', { method: 'POST' })
            setMonthly(saved.dataFinal)
            return saved
          }} result={() => 'Competência encerrada.'} refresh={() => refresh(true)} />}

      </div>}
    </section>
    {!annual && <QueryContent query={conference}>{data => <section className="card ledger-section">
      <h2>Conferência para fechamento</h2>
      {data.pendencias.map(message => <Alert key={message} tone="warning">{message}</Alert>)}
      <details><summary>Saldos do exercício</summary><BalanceteView report={data.balancete} /></details>
      <DreView report={data.dre} />
      {year.status === 'ABERTO' && <OperationForm compact title="Confirmar fechamento e transferir saldos" errorMessage={closingErrorMessage}
        complete={data.pendencias.length === 0}
        confirm={`Confirma o fechamento de ${year.ano} em ${company?.razaoSocial}, após conferir os saldos e o resultado? As competências serão encerradas e os saldos transferidos ao exercício seguinte.`}
        submit={async () => {
          const saved = await http.request<{ exercicioDestinoId: string }>(url + '/fechamento', { method: 'POST' })
          setAnnual(saved)
          return saved
        }} result={() => 'Fechamento e transferência concluídos.'} refresh={() => refresh(true)} />}
    </section>}</QueryContent>}
    {annual && <section className="card ledger-section"><h2>Continuidade concluída</h2>
      <Alert tone="success">Saldos transferidos ao exercício seguinte.</Alert>
      {successor && <Button onClick={() => {
        select({ companyId, yearId: successor.id })
        navigate('/relatorios?tipo=diario')
      }}>Abrir Livro Diário de {successor.ano}</Button>}
    </section>}
    {baseDate && <QueryContent query={reconciliation}>{data => <ReconciliationResults key={data.dataBase} data={data} />}</QueryContent>}
  </>
}

function ReconciliationResults({ data }: { data: Reconciliation }) {
  const [filter, setFilter] = useState('')
  const counts = new Map<string, number>()
  for (const item of data.itens) counts.set(item.diagnostico, (counts.get(item.diagnostico) ?? 0) + 1)
  const categories = [...new Set([...Object.keys(diagnostics), ...counts.keys()])].filter(code => counts.has(code))
  const selection = counts.has(filter) ? filter : ''
  const rows = selection ? data.itens.filter(item => item.diagnostico === selection) : data.itens
  return <>
    <section className="card ledger-section">
      <h2>Conciliação em <DateValue value={data.dataBase} /></h2>
      {categories.length > 0 && <>
        <dl className="facts ledger-figures operation-figures">
          {categories.map(code => <div key={code}><dt>{diagnostics[code] ?? code}</dt><dd>{counts.get(code)}</dd></div>)}
        </dl>
        <div className="account-filters"><Select label="Filtrar por diagnóstico" value={selection} onChange={event => setFilter(event.target.value)}>
          <option value="">Todos os diagnósticos</option>
          {categories.map(code => <option key={code} value={code}>{diagnostics[code] ?? code}</option>)}
        </Select></div>
        <p className="hint" role="status">{rows.length} de {data.itens.length} linhas no recorte.</p>
      </>}
    </section>
    {rows.length ? <DataTable label="Conciliação operacional" headers={['Controle e conta', 'Saldo contábil', 'Saldo operacional', 'Diferença', 'Diagnóstico']}>
      {rows.map(item => <tr key={item.modulo + item.conta.id}>
        <th scope="row">{item.conta.codigo} · {item.conta.nome}<small>{enumLabel(item.modulo)}</small></th>
        <td className="money"><MoneyValue value={item.saldoContabil} /></td><td className="money"><MoneyValue value={item.saldoOperacional} /></td>
        <td className="money"><MoneyValue value={item.diferenca} /></td>
        <td>{diagnostics[item.diagnostico] ?? item.diagnostico}
          {item.saldoPendenteDeImportacao != null && <small>Pendente de importação <MoneyValue value={item.saldoPendenteDeImportacao} /></small>}
          {item.saldoManualLiquido != null && <small>Saldo manual <MoneyValue value={item.saldoManualLiquido} /></small>}
          {item.diagnostico === 'SALDO_PENDENTE_DE_IMPORTACAO' && item.modulo === 'ESTOQUE' &&
            <div><ActionLink secondary to="/estoque/inicial">Revisar importação inicial</ActionLink></div>}
        </td>
      </tr>)}
    </DataTable> : <EmptyState title="Nenhum controle auxiliar no recorte" />}
    <div className="actions"><ActionLink secondary to="/estoque">Estoque</ActionLink>
      <ActionLink secondary to="/lancamentos">Lançamentos</ActionLink></div>
  </>
}
