import { useLocation } from 'react-router'
import { ArrowRight, Building2 } from 'lucide-react'
import { ActionLink, Alert, Button, EmptyState, Loading, PageHeader, Status } from '../../components/ui'
import { useNewEntry } from '../accounting/entry-context'
import { localDate, monthName } from '../../lib/calendar'
import { companyPath, useCompanyContext } from './context'

export function Overview() {
  const openEntry = useNewEntry()
  const { company, companies, year, years, period, periods } = useCompanyContext()
  const { state } = useLocation()
  return <>
    <PageHeader title="Visão geral" description="Acompanhe a empresa selecionada e seu calendário contábil." />
    {state?.created && <Alert tone="success">Empresa cadastrada. Confira o exercício e as competências disponíveis no seletor.</Alert>}
    {companies.data && !company && <EmptyState title="Comece pela sua primeira empresa">
      <p>Cadastre a empresa e informe o início da escrituração. O SysFati prepara o plano de contas e o calendário.</p>
      <ActionLink to="/empresas/nova">Cadastrar empresa <ArrowRight size={16} aria-hidden /></ActionLink>
    </EmptyState>}
    {company && <>
      <section className="card overview-card">
        <div className="company-heading">
          <span className="tile-icon"><Building2 size={23} aria-hidden /></span>
          <div><h2>{company.razaoSocial}</h2>{company.nomeFantasia && <p>{company.nomeFantasia}</p>}</div>
          <Status active={company.ativa} />
        </div>
        <dl className="facts timeline">
          <div><dt>Exercício selecionado</dt><dd>{year ? year.ano : '—'}
            {year && <Status active={year.status === 'ABERTO'} yes="Aberto" no="Encerrado" />}</dd></div>
          <div><dt>Competência selecionada</dt><dd>{period ? `${monthName(period.mes)} de ${period.ano}` : '—'}
            {period && <><Status active={period.status === 'ABERTO'} yes="Aberta" no="Encerrada" />
              <p>{localDate(period.inicio)} a {localDate(period.fim)}</p></>}</dd></div>
        </dl>
        {(years.isPending || (year && periods.isPending)) && <Loading label="Carregando calendário…" />}
        {years.data?.length === 0 && <p>Esta empresa ainda não possui exercício cadastrado.</p>}
        {year && periods.data?.length === 0 && <p>Este exercício ainda não possui competências cadastradas.</p>}
        <div className="actions"><ActionLink secondary to={companyPath(company.id)}>Ver dados da empresa <ArrowRight size={16} aria-hidden /></ActionLink></div>
      </section>
      {!company.ativa && <Alert tone="warning">Empresa arquivada. O cadastro e o calendário estão disponíveis para consulta.</Alert>}
      <section className="card account-card">
        <h2>Escrituração e relatórios</h2>
        <div className="actions">
          {company.ativa && year?.status === 'ABERTO' && period?.status === 'ABERTO' &&
            <Button onClick={openEntry}>Novo lançamento</Button>}
          <ActionLink secondary to="/plano-contas">Plano de contas</ActionLink>
          {year && <ActionLink secondary to="/relatorios">Consultar relatórios</ActionLink>}
          {company.ativa && <ActionLink secondary to="/estoque">Gerenciar estoque</ActionLink>}
        </div>
      </section>
    </>}
  </>
}
