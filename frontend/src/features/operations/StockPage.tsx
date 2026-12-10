import { useLayoutEffect, useRef, useState } from 'react'
import { Link, useParams, useSearchParams } from 'react-router'
import { useQuery } from '@tanstack/react-query'
import { ActionLink, Alert, Button, DataTable, EmptyState, ErrorState, Input, PageHeader, Select } from '../../components/ui'
import { readField } from '../../hooks/use-command'
import { formatDecimal } from '../../lib/decimal'
import { ContextRequired, DateValue } from '../accounting/Controls'
import { eligible } from '../accounting/model'
import { usePlan } from '../accounting/queries'
import type { EntryDetail } from '../accounting/types'
import { BatchRows, ContextDate, DecimalInput, EntryReference, MoneyValue, OpenContextHint, OpeningPicker, OperationForm,
  PlanAccount, QueryContent, ReversalResult, purchaseAccounts, readDecimal, salesAccounts, useOperationalApi,
  useOperationalContext, useOperationalRead } from './shared'
import type { Product, Reversal, StockMovement, StockResult, StockSheet } from './types'

const stock = '/estoque'
const products = stock + '/produtos'
const productUrl = (id: string) => products + '/' + encodeURIComponent(id)
const parent = { label: 'Estoque', to: stock }

type StockView = 'products' | 'movements' | 'peps' | 'position'

export function StockPage({ view = 'products' }: { view?: StockView }) {
  const context = useOperationalContext()
  const { id } = useParams()
  return <StockScope key={context.scope + '/' + view + '/' + (id ?? '')} id={id} view={view} />
}

function StockScope({ id, view }: { id?: string; view: StockView }) {
  const { company, companyId, active } = useOperationalContext()
  if (!company) return <><PageHeader title="Estoque" /><ContextRequired /></>
  if (!active) return <><PageHeader title="Estoque" /><Alert tone="warning">O serviço de estoque exige uma empresa ativa. Consulte os lançamentos e relatórios da empresa arquivada.</Alert></>
  if (view === 'position') return <StockPosition company={companyId} />
  if (view === 'movements' || view === 'peps') return <StockSelection company={companyId} view={view} />
  return id ? <ProductSheet company={companyId} id={id} view="movements" /> : <Catalog company={companyId} />
}

function StockSelection({ company, view }: { company: string; view: 'movements' | 'peps' }) {
  const query = useOperationalRead<Product[]>(company, products)
  const [search, setSearch] = useSearchParams()
  const selected = search.get('produto') ?? ''
  return <>
    <PageHeader title={view === 'peps' ? 'Ficha PEPS' : 'Entradas e Saídas'}
      description={view === 'peps' ? 'Consulte movimentos, lotes e a origem de cada consumo.' : 'Registre compras e vendas com contabilização integrada.'} />
    <QueryContent query={query}>{items => <Select label="Produto" value={selected} onChange={event => setSearch({ produto: event.target.value })}>
      <option value="">Selecione um produto</option>
      {items.map(item => <option key={item.id} value={item.id}>{item.codigo} · {item.descricao}</option>)}
    </Select>}</QueryContent>
    {selected && query.data?.some(item => item.id === selected) && <ProductSheet key={selected} company={company} id={selected} view={view} />}
  </>
}

function StockPosition({ company }: { company: string }) {
  const query = useOperationalRead<{ produto: Product; saldo: StockSheet['saldo'] }[]>(company, stock + '/posicao')
  return <>
    <PageHeader title="Posição de Estoque" description="Quantidade e valor disponíveis atualmente. Esta consulta não representa uma posição histórica." />
    <QueryContent query={query}>{items => items.length ? <DataTable label="Posição de Estoque" headers={['Código', 'Produto', 'Quantidade disponível', 'Valor contábil']}>
      {items.map(({ produto, saldo }) => <tr key={produto.id}><td>{produto.codigo}</td>
        <th scope="row"><Link to={'/estoque/peps?produto=' + produto.id}>{produto.descricao}</Link></th>
        <td>{formatDecimal(saldo.quantidade)} {produto.unidade}</td><td><MoneyValue value={saldo.valor} /></td></tr>)}
    </DataTable> : <EmptyState title="Nenhum produto cadastrado" />}</QueryContent>
  </>
}

function Consumption({ company, product, movement }: { company: string; product: string; movement: string }) {
  const [expanded, expand] = useState(false)
  const query = useOperationalRead<{ entradaId: string; quantidade: string; valor: string }[]>(company,
    productUrl(product) + '/saidas/' + movement + '/alocacoes', expanded)
  return <details onToggle={event => expand(event.currentTarget.open)}><summary>Lotes consumidos</summary>
    {expanded && <QueryContent query={query}>{items => <ul>{items.map(item => <li key={item.entradaId}>
      Lote {item.entradaId}: {formatDecimal(item.quantidade)} · <MoneyValue value={item.valor} />
    </li>)}</ul>}</QueryContent>}
  </details>
}

function Catalog({ company }: { company: string }) {
  const query = useOperationalRead<Product[]>(company, products)
  const { base, http, refresh } = useOperationalApi(company)
  return <>
    <PageHeader title="Produtos" description="Cadastre produtos e gerencie sua identificação e situação."
      action={<ActionLink secondary to="/estoque/inicial">Estoque inicial</ActionLink>} />
    <QueryContent query={query}>{items => items.length ? <DataTable label="Produtos cadastrados" headers={['Código', 'Descrição', 'Unidade', 'Situação']}>
      {items.map(item => <tr key={item.id}><td>{item.codigo}</td><th scope="row"><Link to={productUrl(item.id)}>{item.descricao}</Link></th>
        <td>{item.unidade}</td><td>{item.ativo ? 'Ativo' : 'Inativo'}</td></tr>)}
    </DataTable> : <EmptyState title="Nenhum produto cadastrado" />}</QueryContent>
    <OperationForm title="Cadastrar produto" confirm="Revise o código, a descrição e a unidade antes de criar o produto."
      refresh={refresh} complete={false} result={(item: Product) => <Link to={productUrl(item.id)}>Consultar {item.descricao}</Link>}
      submit={values => http.request(base + products, { method: 'POST', body: {
        codigo: readField(values, 'codigo'), descricao: readField(values, 'descricao'), unidade: readField(values, 'unidade'),
      } })}>
      <Input label="Código" name="codigo" required />
      <Input label="Descrição" name="descricao" required />
      <Input label="Unidade de medida" name="unidade" required hint="Por exemplo, UN ou KG." />
    </OperationForm>
  </>
}

function ProductSheet({ company, id, view }: { company: string; id: string; view: 'movements' | 'peps' }) {
  const query = useOperationalRead<StockSheet>(company, productUrl(id))
  if (!query.data) return <QueryContent query={query}>{() => null}</QueryContent>
  return <>
    {query.isRefetchError && <ErrorState error={query.error} retry={() => void query.refetch()} />}
    <ProductContent view={view} company={company} sheet={query.data} current={query.isSuccess && !query.isFetching} />
  </>
}

type StockAction = { kind: 'compras' | 'vendas' } | { kind: 'atividade'; activate: boolean } | { kind: 'estorno'; movement: StockMovement }

function ProductContent({ company, sheet, current, view }: { company: string; sheet: StockSheet; current: boolean; view: 'movements' | 'peps' }) {
  const { produto, saldo, movimentos, reversoes } = sheet
  const [action, setAction] = useState<StockAction>()
  const operation = useRef<HTMLDivElement>(null)
  const opener = useRef<HTMLButtonElement>(null)
  const balance = useRef<HTMLHeadingElement>(null)
  const { base, http, key, refresh } = useOperationalApi(company)
  const { calendar, open, period } = useOperationalContext()
  const plan = usePlan(company)
  const selected = action?.kind === 'estorno' ? action.movement : undefined
  const reversed = new Map(reversoes.map(item => [item.operacaoOriginalId, item]))
  // A ficha vem na ordem do histórico. O servidor verifica a sequência efetiva no comando.
  const latest = movimentos.filter(item => !reversed.has(item.id) && item.lancamentoId)
    .reduce<StockMovement | undefined>((last, item) => !last || item.data >= last.data ? item : last, undefined)
  const latestEntryId = latest?.lancamentoId
  const latestEntry = useQuery({
    queryKey: [...key, 'entry', latestEntryId], enabled: view === 'movements' && open && !!latestEntryId,
    queryFn: ({ signal }) => http.request<EntryDetail>(base + '/lancamentos/' + latestEntryId, { signal }),
  })
  useLayoutEffect(() => {
    if (action) operation.current?.focus()
  }, [action])
  function show(next: StockAction, button: HTMLButtonElement) {
    opener.current = button
    setAction(next)
  }
  function close() {
    setAction(undefined)
    if (opener.current?.isConnected) opener.current.focus()
    else balance.current?.focus()
  }
  return <>
    <PageHeader title={produto.descricao} parent={parent} description={produto.codigo + ' · ' + produto.unidade + ' · ' + (produto.ativo ? 'Ativo' : 'Inativo')} />
    <section className="card ledger-section"><h2 ref={balance} tabIndex={-1}>Posição de estoque</h2>
      <dl className="facts ledger-figures operation-figures"><div><dt>Quantidade</dt><dd>{formatDecimal(saldo.quantidade)} {produto.unidade}</dd></div>
        <div><dt>Valor contábil</dt><dd><MoneyValue value={saldo.valor} /></dd></div></dl>
      <div className="actions">
        {view === 'movements' && produto.ativo && open && <>
          <Button aria-expanded={action?.kind === 'compras'} onClick={event => show({ kind: 'compras' }, event.currentTarget)}>Registrar compra</Button>
          <Button variant="secondary" aria-expanded={action?.kind === 'vendas'} onClick={event => show({ kind: 'vendas' }, event.currentTarget)}>Registrar venda</Button>
        </>}
        {view === 'movements' && <Button variant="secondary" aria-expanded={action?.kind === 'atividade'}
          onClick={event => show({ kind: 'atividade', activate: !produto.ativo }, event.currentTarget)}>Alterar atividade</Button>}
      </div>
      {!open && <OpenContextHint />}
    </section>
    {action && <div ref={operation} tabIndex={-1} className="operation-stack">
      <div><Button variant="secondary" onClick={close}>Voltar à ficha</Button></div>
      {action.kind === 'atividade' && <OperationForm key={String(action.activate)} title={action.activate ? 'Ativar produto' : 'Inativar produto'}
        confirm="A atividade do produto muda e seu histórico permanece disponível." refresh={refresh}
        submit={() => http.request<Product>(base + productUrl(produto.id), { method: 'PATCH', body: { ativo: action.activate } })}
        result={item => item.ativo ? 'Produto ativo.' : 'Produto inativo.'} />}
      {(action.kind === 'compras' || action.kind === 'vendas') && produto.ativo && open && calendar && period && <QueryContent query={plan}>{chart => {
        const purchase = action.kind === 'compras'
        return <OperationForm key={action.kind} title={purchase ? 'Compra de mercadorias' : 'Venda de mercadorias'}
          confirm={`Registrar ${purchase ? 'compra' : 'venda'} de ${produto.descricao} no período selecionado e escriturar o lançamento correspondente?`}
          refresh={refresh} submit={values => http.request<StockResult>(base + stock + '/' + action.kind, {
            method: 'POST', body: { ...calendar, produtoId: produto.id, data: readField(values, 'data'),
              quantidade: readDecimal(values, 'quantidade', 6), valorUnitario: readDecimal(values, 'valorUnitario', 8),
              historico: readField(values, 'historico'), contrapartidaId: readField(values, 'contrapartidaId') },
          })}
          result={item => <div className="ledger-section">
            <p>{purchase ? 'Compra registrada.' : 'Venda registrada.'}</p>
            <dl className="facts ledger-figures operation-figures">
              <div><dt>Quantidade movimentada</dt><dd>{formatDecimal(item.quantidade)} {produto.unidade}</dd></div>
              <div><dt>{purchase ? 'Valor comercial' : 'Receita da venda'}</dt><dd><MoneyValue value={item.valorComercial} /></dd></div>
              <div><dt>{purchase ? 'Custo de entrada' : 'CMV (PEPS)'}</dt><dd><MoneyValue value={item.custoEstoque} /></dd></div>
            </dl>
            {current && movimentos.some(movement => movement.id === item.movimentoId)
              ? <p>Saldo atualizado: {formatDecimal(saldo.quantidade)} {produto.unidade} · Valor contábil do estoque <MoneyValue value={saldo.valor} /></p>
              : <p>O saldo após esta operação ainda precisa ser confirmado pela consulta da ficha.</p>}
            <EntryReference company={company} id={item.lancamentoId} number={item.numeroContabil} /></div>}>
          <ContextDate period={period} />
          <div className="account-two"><DecimalInput label="Quantidade" name="quantidade" scale={6} />
            <DecimalInput label={purchase ? 'Custo unitário' : 'Preço unitário'} name="valorUnitario" scale={8} /></div>
          <PlanAccount accounts={chart.contas.filter(eligible)} label="Contrapartida" name="contrapartidaId"
            codes={purchase ? purchaseAccounts : salesAccounts} />
          <Input label="Histórico" name="historico" required />
        </OperationForm>
      }}</QueryContent>}
      {selected && open && period && <OperationForm key={selected.id} title="Estornar movimento"
        confirm="O backend confere o último movimento efetivo e apura as partidas de reversão." refresh={refresh}
        submit={values => http.request<Reversal>(base + stock + '/movimentos/' + selected.id + '/estornos', {
          method: 'POST', body: { periodoDestinoId: period.id, data: readField(values, 'data'), historico: readField(values, 'historico') },
        })} result={reversal => <ReversalResult company={company} reversal={reversal} />}>
        <p>Movimento de <DateValue value={selected.data} /> · {selected.tipo === 'ENTRADA' ? 'Entrada' : 'Saída'}</p>
        <EntryReference company={company} id={selected.lancamentoId} label="Lançamento original" />
        <ContextDate period={period} minimum={selected.data} /><Input label="Histórico do estorno" name="historico" required />
      </OperationForm>}
    </div>}
    {view === 'peps' && sheet.lotes?.length > 0 && <DataTable label="Ficha PEPS por lote" headers={['Data de entrada', 'Lote', 'Quantidade original', 'Custo unitário', 'Quantidade restante', 'Valor restante']}>
      {sheet.lotes.map(lote => <tr key={lote.entradaId}><td><DateValue value={lote.data} /></td><th scope="row">{lote.entradaId}</th>
        <td>{formatDecimal(lote.quantidadeOriginal)}</td><td>{formatDecimal(lote.custoUnitario, 2)}</td>
        <td>{formatDecimal(lote.quantidadeRestante)}</td><td><MoneyValue value={lote.valorRestante} /></td></tr>)}
    </DataTable>}
    {movimentos.length ? <DataTable label="Movimentos de estoque" headers={['Data', 'Tipo', 'Quantidade', 'Custo total', 'Referências']}>
      {movimentos.map(item => <tr key={item.id}><td><DateValue value={item.data} /></td>
        <th scope="row">{item.tipo === 'ENTRADA' ? 'Entrada' : 'Saída'}</th>
        <td className="money">{formatDecimal(item.quantidade)}</td><td className="money"><MoneyValue value={item.valorTotal} /></td>
        <td>{item.lancamentoId && <EntryReference company={company} id={item.lancamentoId} />}
          {view === 'peps' && item.tipo === 'SAIDA' && <Consumption company={company} product={produto.id} movement={item.id} />}
          {reversed.get(item.id) && <div><ReversalResult company={company} reversal={reversed.get(item.id)!} /></div>}
          {view === 'movements' && open && latest?.id === item.id && <QueryContent query={latestEntry}>{({ lancamento }) =>
            lancamento.origem === 'ESTOQUE' && lancamento.status === 'CONFIRMADO'
              ? <div><Button variant="secondary" aria-expanded={selected?.id === item.id}
                onClick={event => show({ kind: 'estorno', movement: item }, event.currentTarget)}>Preparar estorno</Button></div>
              : null}</QueryContent>}</td></tr>)}
    </DataTable> : <EmptyState title="Nenhum movimento registrado" />}
  </>
}

export function StockOpeningPage() {
  const { companyId, scope, active, year, years } = useOperationalContext()
  return <>
    <PageHeader title="Estoque inicial" parent={parent} description="Importe lotes da abertura confirmada. O controle auxiliar reutiliza o valor já contabilizado nessa abertura." />
    {active && year ? <StockOpening key={scope} company={companyId} year={year.id}
      first={years.data?.slice(0, 1).map(item => item.id) ?? []} /> : <ContextRequired year />}
  </>
}

function StockOpening({ company, year, first }: { company: string; year: string; first: string[] }) {
  const query = useOperationalRead<Product[]>(company, products)
  const { base, http, refresh } = useOperationalApi(company)
  return <QueryContent query={query}>{items => <BatchRows
    parse={values => ({ produtoId: readField(values, 'produtoId'), quantidade: readDecimal(values, 'quantidade', 6),
      custoUnitario: readDecimal(values, 'custoUnitario', 8) })}
    label={row => `${items.find(item => item.id === row.produtoId)?.descricao} · ${formatDecimal(row.quantidade)} × ${formatDecimal(row.custoUnitario)}`}
    submit={lotes => <OperationForm title="Importar estoque inicial" confirm={`Importar ${lotes.length} lote(s) vinculados à abertura selecionada?`}
      refresh={refresh} submit={values => http.request<StockMovement[]>(base + stock + '/saldos-iniciais', {
        method: 'POST', body: { aberturaId: readField(values, 'aberturaId'), lotes },
      })} result={records => <div>{records.length} movimento(s) de importação registrado(s). <Link to={stock}>Consultar produtos</Link></div>}>
      <OpeningPicker company={company} year={year} years={first} />
    </OperationForm>}>
    <Select label="Produto do lote" name="produtoId" required><option value="">Selecione o produto</option>
      {items.filter(item => item.ativo).map(item => <option key={item.id} value={item.id}>{item.codigo} · {item.descricao}</option>)}</Select>
    <DecimalInput label="Quantidade do lote" name="quantidade" scale={6} />
    <DecimalInput label="Custo unitário do lote" name="custoUnitario" scale={8} />
  </BatchRows>}</QueryContent>
}
