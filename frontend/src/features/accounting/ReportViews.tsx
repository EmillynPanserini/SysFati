import { Link } from 'react-router'
import { useState } from 'react'
import { ActionLink, Alert, Button, DataTable, Dialog, EmptyState } from '../../components/ui'
import { formatMoney } from '../../lib/decimal'
import { DateValue } from './Controls'
import { cents, fromCents, entryUrl, enumLabel, origins, statuses } from './model'
import type { Balancete, Balanco, Diario, Dre, Razao, Saldo } from './report-types'
import type { Side } from './types'

function Money({ value }: { value: string | null }) {
  return <td className="money">{formatMoney(value)}</td>
}

function Split({ side, value }: { side: Side; value: string }) {
  return <><Money value={side === 'DEBITO' ? value : null} /><Money value={side === 'CREDITO' ? value : null} /></>
}

function saldoNatureza(saldo: Saldo) {
  return saldo.natureza ?? (saldo.valor.startsWith('-') ? 'CREDOR' : /^0+(?:\.0+)?$/.test(saldo.valor) ? 'ZERADO' : 'DEVEDOR')
}

function SaldoCell({ saldo }: { saldo: Saldo }) {
  const natureza = saldoNatureza(saldo)
  return <td className="money">{formatMoney(saldo.valor.replace(/^-/, ''))} <small>{enumLabel(natureza)}</small></td>
}

function Figures({ values }: { values: [string, string][] }) {
  return <dl className="facts ledger-figures">{values.map(([label, amount]) => <div key={label}><dt>{label}</dt><dd>{formatMoney(amount)}</dd></div>)}</dl>
}

export function DiarioView({ report, company }: { report: Diario; company: string }) {
  const [showReversals, setShowReversals] = useState(false)
  const [selected, setSelected] = useState<Diario['lancamentos'][number]>()
  const rows = report.lancamentos.filter(e => showReversals || (e.status !== 'ESTORNADO' && e.origem !== 'ESTORNO'))
  const account = (entry: Diario['lancamentos'][number], side: Side) => {
    const parts = entry.partidas.filter(p => p.tipo === side)
    return parts.length === 1 ? `${parts[0]!.codigoConta} · ${parts[0]!.nomeConta}` : `Múltiplas contas (${parts.length})`
  }
  return <>
    <label className="checkbox"><input type="checkbox" checked={showReversals} onChange={e => setShowReversals(e.target.checked)} /> Exibir lançamentos originais estornados e estornos</label>
    <p className="hint">Este filtro altera apenas a visualização. Totais e documentos oficiais incluem originais e reversões nos respectivos períodos.</p>
    {!rows.length ? <EmptyState title="Nenhum lançamento escriturado no recorte" /> :
      // Tabela única (HOM-15). Em telas estreitas, Data, Débito e Crédito passam para dentro da célula do histórico
      // (journal-compact), com a ação Exibir; as colunas separadas saem só por CSS (display: none), então cada dado
      // e cada botão aparece uma única vez, também para leitores de tela.
      <div className="journal"><DataTable label="Livro Diário" headers={['Referência', 'Data', 'Descrição / histórico', 'Débito', 'Crédito', 'Valor', 'Ações']}>
        {rows.map(entry => <tr key={entry.referencia.id}>
          <th scope="row">{entry.referencia.numero}</th><td><DateValue value={entry.data} /></td>
          <td>{entry.historico}{entry.partidas.length > 2 && <small>Lançamento composto</small>}
            <small className="journal-compact"><DateValue value={entry.data} /></small>
            <small className="journal-compact">Débito: <span>{account(entry, 'DEBITO')}</span></small>
            <small className="journal-compact">Crédito: <span>{account(entry, 'CREDITO')}</span></small>
            <span className="journal-compact journal-action"><Button variant="secondary" onClick={() => setSelected(entry)}>Exibir {entry.referencia.numero}</Button></span>
          </td>
          <td>{account(entry, 'DEBITO')}</td><td>{account(entry, 'CREDITO')}</td><Money value={entry.totalDebitos} />
          <td><Button variant="secondary" onClick={() => setSelected(entry)}>Exibir {entry.referencia.numero}</Button></td>
        </tr>)}
      </DataTable></div>}
    <section className="card ledger-section"><h2>Totais oficiais do Diário</h2>
      <Figures values={ [['Débitos', report.totalDebitos], ['Créditos', report.totalCreditos]] } />
    </section>
    {selected && <Dialog title={`Lançamento ${selected.referencia.numero}`} onClose={() => setSelected(undefined)}>
      <p><DateValue value={selected.data} /> · {origins[selected.origem]} · {statuses[selected.status]}</p>
      <p className="ledger-history">{selected.historico}</p>
      {selected.original && <Link to={entryUrl({ empresaId: company, id: selected.original.id })}>Original nº {selected.original.numero}</Link>}
      <DataTable label={`Partidas do lançamento ${selected.referencia.numero}`} headers={['Conta', 'Histórico da partida', 'Débito', 'Crédito']}>
        {selected.partidas.map(line => <tr key={line.id}><th scope="row">{line.codigoConta} · {line.nomeConta}</th>
          <td className="ledger-history">{line.historico ?? '—'}</td><Split side={line.tipo} value={line.valor} /></tr>)}
        <tr className="ledger-total"><th colSpan={2} scope="row">Totais do lançamento</th><Money value={selected.totalDebitos} /><Money value={selected.totalCreditos} /></tr>
      </DataTable>
      {selected.status === 'CONFIRMADO' && ['MANUAL','ABERTURA'].includes(selected.origem) &&
        <ActionLink secondary to={entryUrl({ empresaId: company, id: selected.referencia.id }) + '/estornar'}>Preparar estorno</ActionLink>}
      <Button variant="secondary" onClick={() => setSelected(undefined)}>Fechar</Button>
    </Dialog>}
  </>
}

export function RazaoView({ report, company }: { report: Razao | { contas: Razao[] }; company: string }) {
  const accounts = 'contas' in report ? report.contas : [report]
  if (!accounts.length) return <EmptyState title="Nenhuma conta com saldo ou movimento no recorte" />
  return <>{accounts.map(book => <section className="card ledger-section" key={book.conta.id}>
    <h2>{book.conta.codigo} · {book.conta.nome}</h2>
    <p>Natureza da conta {enumLabel(book.conta.natureza)}</p>
    <div className="razao-summary" role="group" aria-label="Saldos da conta"><dl>
      {([['Saldo anterior', book.saldos.saldoAnterior], ['Débitos', null, book.saldos.totalDebitos], ['Créditos', null, book.saldos.totalCreditos], ['Saldo final', book.saldos.saldoFinal]] as const).map(([label, saldo, total]) => <div key={label}>
        <dt>{label}</dt>
        <dd><span>{formatMoney(saldo ? saldo.valor.replace(/^-/, '') : total)}</span><small>{saldo ? enumLabel(saldoNatureza(saldo)) : ''}</small></dd>
      </div>)}
    </dl></div>
    {book.movimentos.length === 0 ? <p>Sem movimentos no recorte.</p> :
      <DataTable label="Movimentos do Razão" headers={['Data', 'Lançamento', 'Histórico', 'Débito', 'Crédito', 'Saldo acumulado']}>
        {book.movimentos.map(item => <tr key={item.partidaId}><td><DateValue value={item.data} /></td>
          <th scope="row"><Link to={entryUrl({ empresaId: company, id: item.lancamentoId })}>Nº {item.numeroLancamento}</Link>
            <small>{origins[item.origem]} · {statuses[item.status]}</small></th>
          <td className="ledger-history">{item.historicoLancamento}{item.historicoPartida && <small>{item.historicoPartida}</small>}</td>
          <Split side={item.tipo} value={item.valor} /><SaldoCell saldo={item.saldoAcumulado} />
        </tr>)}
      </DataTable>}
  </section>)}</>
}

export function BalanceteView({ report }: { report: Balancete }) {
  const totals = report.totais
  const levels = new Map(report.linhas.map(({ conta }) => [conta.id, conta.contaPaiId]))
  function depth(id: string) {
    let parent = levels.get(id)
    let count = 0
    while (parent && count < levels.size) { count++; parent = levels.get(parent) }
    return count
  }
  return <>
    <section className="card ledger-section">
      <h2>Equilíbrio contábil</h2>
      <p>Saldo anterior {report.equilibrio.saldoAnterior ? 'equilibrado' : 'em diferença'} · Movimentos {report.equilibrio.movimentos ? 'equilibrados' : 'em diferença'} · Saldo final {report.equilibrio.saldoFinal ? 'equilibrado' : 'em diferença'}</p>
      <Figures values={[
        ['Anterior devedor', totals.saldoAnteriorDevedor], ['Anterior credor', totals.saldoAnteriorCredor],
        ['Débitos', totals.debitos], ['Créditos', totals.creditos],
        ['Final devedor', totals.saldoFinalDevedor], ['Final credor', totals.saldoFinalCredor],
      ]} />
    </section>
    {report.linhas.length === 0 ? <EmptyState title="Nenhuma conta com saldo ou movimento no recorte" /> :
      <DataTable label="Contas do Balancete" headers={['Conta', 'Saldo anterior', 'Débitos', 'Créditos', 'Saldo final devedor', 'Saldo final credor']}>
        {report.linhas.map(({ conta, saldos }) => <tr key={conta.id} className={conta.tipo === 'SINTETICA' ? 'ledger-total' : undefined}>
          <th scope="row" style={{ paddingInlineStart: 16 + depth(conta.id) * 14 }}>
            {conta.codigo} · {conta.nome}<small>{conta.tipo === 'SINTETICA' ? 'Sintética' : 'Analítica'}{!conta.ativa && ' · Inativa'}</small>
          </th><SaldoCell saldo={saldos.saldoAnterior} /><Money value={saldos.totalDebitos} /><Money value={saldos.totalCreditos} />
          <Money value={saldoNatureza(saldos.saldoFinal) === 'DEVEDOR' ? saldos.saldoFinal.valor.replace('-', '') : '0.00'} />
          <Money value={saldoNatureza(saldos.saldoFinal) === 'CREDOR' ? saldos.saldoFinal.valor.replace('-', '') : '0.00'} />
        </tr>)}
      </DataTable>}
  </>
}

export function BalancoView({ report }: { report: Balanco }) {
  return <>
    <section className="card ledger-section"><h2>Posição patrimonial</h2>
      <Alert tone={report.equilibrado ? 'success' : 'warning'}>{report.equilibrado ? 'Balanço equilibrado' : 'Há diferença patrimonial'}</Alert>
      <Figures values={[
        ['Ativo', report.ativo], ['Passivo', report.passivo], ['Patrimônio líquido', report.patrimonioLiquido],
        ['Passivo + Patrimônio líquido', fromCents(cents(report.passivo) + cents(report.patrimonioLiquido))],
        ['Diferença patrimonial', report.diferencaPatrimonial],
      ]} />
    </section>
    <div className="balance-sheet">{[true, false].map(asset => <div key={String(asset)} className="balance-column">
      <h2>{asset ? 'Ativo' : 'Passivo e Patrimônio Líquido'}</h2>
      {report.secoes.filter(section => section.classificacao.startsWith('ATIVO') === asset).map(section => <section className="card ledger-section" key={section.classificacao}>
      <h2>{enumLabel(section.classificacao)}</h2>
      <DataTable label={enumLabel(section.classificacao)} headers={['Conta', 'Valor']}>
        {section.linhas.map(line => <tr key={line.conta.id}>
          <th scope="row">{line.conta.codigo} · {line.conta.nome}{line.conta.contaRedutora && <small>Conta redutora</small>}</th>
          <Money value={line.valorApresentado} />
        </tr>)}
        <tr className="ledger-total"><th scope="row">Total da seção</th><Money value={section.total} /></tr>
        {section.classificacao === 'PATRIMONIO_LIQUIDO' && cents(report.resultadoNaoEncerrado) !== 0n && <>
          <tr><th scope="row">Resultado do exercício ainda não encerrado</th><Money value={report.resultadoNaoEncerrado} /></tr>
          <tr className="ledger-total"><th scope="row">Patrimônio Líquido com resultado</th><Money value={report.patrimonioLiquido} /></tr>
        </>}
      </DataTable>
    </section>)}</div>)}</div>
  </>
}

const resultRubrics = new Set(['RECEITA_LIQUIDA', 'RESULTADO_BRUTO', 'RESULTADO_OPERACIONAL', 'RESULTADO_ANTES_DOS_TRIBUTOS', 'RESULTADO_LIQUIDO'])
const dreLabel: Record<string, string> = {
  RECEITA_LIQUIDA: 'Receita líquida', DEDUCOES_RECEITA: 'Deduções da receita', RESULTADO_LIQUIDO: 'Resultado líquido',
  TRIBUTOS_SOBRE_RESULTADO: 'Tributos sobre o resultado', RESULTADO_ANTES_DOS_TRIBUTOS: 'Resultado antes dos tributos',
}
const valuesHeaders = ['Movimentos econômicos', 'Abertura importada', 'Estornos de abertura', 'Acumulado até o fim']

function DreValues({ values }: { values: Dre['linhas'][number]['valores'] }) {
  return <><Money value={values.movimentosEconomicos} /><Money value={values.aberturaImportada} />
    <Money value={values.estornosDeAbertura} /><Money value={values.acumuladoAteFim} /></>
}

export function DreView({ report }: { report: Dre }) {
  return <>
    {report.historicoAnteriorAMigracaoSemDetalhamento && <Alert tone="warning">O histórico anterior à migração não possui detalhamento neste exercício.</Alert>}
    {report.incluiAberturaNoResultadoDoIntervalo && <Alert>A apuração do intervalo inclui valores de abertura.</Alert>}
    {report.dataAberturaComResultado && <p>Data da abertura com resultado <DateValue value={report.dataAberturaComResultado} />.</p>}
    <DataTable label="Rubricas da DRE" headers={['Descrição', 'Valor']}>
      {report.linhas.map(line => <tr key={line.rubrica} className={resultRubrics.has(line.rubrica) ? 'ledger-total' : undefined}>
        <th scope="row">{dreLabel[line.rubrica] ?? enumLabel(line.rubrica)}</th>
        <Money value={line.valorDemonstrado} />
      </tr>)}
    </DataTable>
    {report.contas.length > 0 && <details className="card ledger-section">
      <summary>Contas de resultado</summary>
      <DataTable label="Contas de resultado" headers={['Conta', 'Classificação', ...valuesHeaders]}>
        {report.contas.map(item => <tr key={item.conta.id}><th scope="row">{item.conta.codigo} · {item.conta.nome}</th>
          <td>{enumLabel(item.classificacao)}</td><DreValues values={item.valores} /></tr>)}
      </DataTable>
    </details>}
  </>
}
