import { useState } from 'react'
import { Button, DataTable, EmptyState, ErrorState, Input, Loading, PageHeader } from '../../components/ui'
import { useCompanyContext } from '../companies/context'
import { ContextRequired } from './Controls'
import { accountSearchText, enumLabel, matchesAccount } from './model'
import { usePlan } from './queries'
import type { Account } from './types'
import { PlanEditor } from './PlanEditor'

export function PlanPage() {
  const { company } = useCompanyContext()
  return <>
    <PageHeader title="Plano de contas" description="Consulte a estrutura de contas da empresa. Partidas usam contas analíticas ativas." />
    {company ? <PlanContent key={company.id} companyId={company.id} active={company.ativa} /> : <ContextRequired />}
  </>
}

function PlanContent({ companyId, active }: { companyId: string; active: boolean }) {
  const query = usePlan(companyId)
  const [search, setSearch] = useState('')
  const [closed, setClosed] = useState<Set<string>>(new Set())
  const term = accountSearchText(search)

  if (query.isPending) return <Loading />
  if (query.isError) return <ErrorState error={query.error} retry={() => void query.refetch()} />
  const accounts = query.data.contas
  const byParent = new Map<string | null, Account[]>()
  for (const account of accounts) {
    const group = byParent.get(account.contaPaiId) ?? []
    group.push(account)
    byParent.set(account.contaPaiId, group)
  }
  function visible(parent: string | null, depth: number): { account: Account; depth: number }[] {
    return (byParent.get(parent) ?? []).flatMap(account => [
      { account, depth },
      ...(closed.has(account.id) ? [] : visible(account.id, depth + 1)),
    ])
  }
  const rows = term ? accounts.filter(account => matchesAccount(account, term))
    .map(account => ({ account, depth: 0 })) : visible(null, 0)

  return <>
    <PlanEditor companyId={companyId} accounts={accounts} active={active} />
    <section className="card account-filters">
      <Input label="Buscar por código ou descrição" type="search" value={search} onChange={event => setSearch(event.target.value)} />
      {term && <p className="hint">Resultados filtrados, apresentados sem recuo hierárquico.</p>}
    </section>
    {rows.length === 0 ? <EmptyState title="Nenhuma conta encontrada" /> :
      <DataTable label="Contas do plano" headers={['Código e conta', 'Grupo', 'Classificação', 'Tipo', 'Situação']}>
        {rows.map(({ account, depth }) => <tr key={account.id}>
          <th scope="row">
            <div className="ledger-account" style={{ paddingInlineStart: depth * 14 }}>
              {!term && byParent.has(account.id) && <Button variant="icon"
                aria-expanded={!closed.has(account.id)}
                aria-label={(closed.has(account.id) ? 'Expandir ' : 'Recolher ') + account.descricao}
                onClick={() => setClosed(previous => {
                  const copy = new Set(previous)
                  if (!copy.delete(account.id)) copy.add(account.id)
                  return copy
                })}>{closed.has(account.id) ? '+' : '−'}</Button>}
              <span><span className="account-code">{account.codigo}</span> {account.descricao}</span>
            </div>
          </th>
          <td>{enumLabel(account.grupo)}</td>
          <td>{enumLabel(account.classificacaoBP ?? account.classificacaoDRE)}{account.redutora && ' · Redutora'}</td>
          <td>{account.tipo === 'ANALITICA' ? 'Analítica' : 'Sintética'}</td>
          <td>{account.ativa ? 'Ativa' : 'Inativa'}</td>
        </tr>)}
      </DataTable>}
  </>
}
