import { Alert, Button, DataTable, ErrorState, Input } from '../../components/ui'
import { readField, useCommand } from '../../hooks/use-command'
import { formatMoney, normalizeDecimal } from '../../lib/decimal'
import { useAccounting } from './queries'
import { DateValue } from './Controls'
import type { Dfc } from './report-types'

export function DfcView({ report, company }: { report: Dfc; company: string }) {
  return <>
    <Alert tone={report.reconciliado ? 'success' : 'warning'}>{report.reconciliado ? 'Variação de caixa conciliada.' : 'Há fluxos pendentes de classificação. A exportação será liberada após a conciliação.'}</Alert>
    <p className="hint">Caixa e equivalentes seguem a classificação no Plano de Contas. Transferências internas e fatos sem caixa são excluídos. Aberturas são apresentadas separadamente.</p>
    {report.pendentes.map(p => <Classification key={p.lancamentoId} item={p} company={company} />)}
    <DataTable label="Fluxos de caixa pelo Método Direto" headers={['Data', 'Referência', 'Histórico', 'Atividade', 'Entrada / saída (R$)']}>
      {report.fluxos.map(f => <tr key={f.lancamentoId + f.atividade}><td><DateValue value={f.data} /></td><td>{f.numero}</td><td>{f.historico}</td><td>{f.atividade}</td><td className="money">{formatMoney(f.valor)}</td></tr>)}
    </DataTable>
    <DataTable label="Conciliação de caixa" headers={['Componente', 'Valor']}>
      {([['Saldo anterior', report.saldoInicial], ['Abertura no recorte', report.ajustesAbertura], ['Operacional', report.operacional], ['Investimento', report.investimento], ['Financiamento', report.financiamento], ['Variação líquida', report.variacaoLiquida], ['Saldo final', report.saldoFinal]]).map(([label, value]) => <tr key={label}><th scope="row">{label}</th><td className="money">{formatMoney(value)}</td></tr>)}
    </DataTable>
  </>
}

function Classification({ item, company }: { item: Dfc['pendentes'][number]; company: string }) {
  const command = useCommand()
  const { http, base, invalidate } = useAccounting(company)
  return <form className="card form" onSubmit={event => void command.run(event, async data => {
    await http.request(base + '/lancamentos/' + item.lancamentoId + '/classificacao-dfc', { method: 'POST', body: {
      operacional: normalizeDecimal(readField(data, 'operacional'), 2), investimento: normalizeDecimal(readField(data, 'investimento'), 2), financiamento: normalizeDecimal(readField(data, 'financiamento'), 2),
    } })
    void invalidate()
  })}>
    <h2>Classificar fluxo nº {item.numero}</h2><p>{item.historico} · Variação: {formatMoney(item.variacao)}</p>
    <p className="hint">Informe os fluxos efetivos: entradas positivas e saídas negativas. Os valores devem reconciliar com o caixa do lançamento. Esta classificação é auditada e não altera a escrituração.</p>
    {command.error != null && <ErrorState error={command.error} />}
    <fieldset className="form clean-fieldset" disabled={command.pending}>
      <Input label="Operacional (R$)" name="operacional" defaultValue="0,00" required />
      <Input label="Investimento (R$)" name="investimento" defaultValue="0,00" required />
      <Input label="Financiamento (R$)" name="financiamento" defaultValue="0,00" required />
      <Button type="submit">Salvar classificação</Button>
    </fieldset>
  </form>
}
