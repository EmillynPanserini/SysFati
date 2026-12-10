import { useState } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useLocation, useNavigate, useParams } from 'react-router'
import { ArrowRight, CircleCheck, Plus } from 'lucide-react'
import { ActionLink, Alert, Button, DataTable, Dialog, EmptyState, ErrorState, Input, Loading, PageHeader, Pagination, Status, useCooldown } from '../../components/ui'
import { useCommand, readField } from '../../hooks/use-command'
import { useSession } from '../auth/session'
import { companiesKey, companyKey, companyPath, useCompanyContext } from './context'
import { refreshCompany } from './company-cache'
import type { Company, CompanyData, Page } from '../../types/api'

const parent = { to: '/empresas', label: 'Empresas' }

export function CompaniesPage() {
  const { user, http } = useSession()
  const { company: selected, select } = useCompanyContext()
  const [page, setPage] = useState(0)
  const navigate = useNavigate()
  const query = useQuery({
    queryKey: [...companiesKey(user!.usuarioId), page],
    queryFn: ({ signal }) => http.request<Page<Company>>(`/empresas?pagina=${page}&tamanho=15`, { signal }),
  })
  return <>
    <PageHeader title="Empresas" description="Consulte os cadastros e escolha a empresa em que deseja trabalhar."
      action={!(query.data?.pagina === 0 && query.data.itens.length === 0)
        ? <ActionLink to="/empresas/nova"><Plus size={17} aria-hidden /> Nova empresa</ActionLink> : undefined} />
    {query.isPending && <Loading label="Carregando empresas…" />}
    {query.isError && <ErrorState error={query.error} retry={() => void query.refetch()} />}
    {query.data && <>
      {query.data.itens.length ? <DataTable headers={['Razão social', 'CNPJ', 'Situação', 'Ações']} label="Empresas cadastradas">
        {query.data.itens.map(company => <tr key={company.id}>
          <th scope="row"><Link to={companyPath(company.id)}>{company.razaoSocial}</Link>
            {company.nomeFantasia && <small>{company.nomeFantasia}</small>}</th>
          <td>{company.cnpj ?? '—'}</td>
          <td><Status active={company.ativa} /></td>
          <td>{selected?.id === company.id ? <SelectedCompany /> : <Button variant="secondary" aria-label={`Selecionar ${company.razaoSocial}`} onClick={() => {
            select({ companyId: company.id }); navigate('/relatorios?tipo=diario')
          }}>Selecionar <ArrowRight size={15} aria-hidden /></Button>}</td>
        </tr>)}
      </DataTable> : <EmptyState title={page === 0 ? 'Nenhuma empresa cadastrada' : 'Nenhuma empresa nesta página'}>
        {page === 0 && <><p>Cadastre uma empresa para começar a trabalhar com seu calendário contábil.</p>
          <ActionLink to="/empresas/nova"><Plus size={17} aria-hidden /> Nova empresa</ActionLink></>}
      </EmptyState>}
      {(page > 0 || query.data.temProxima) && <Pagination page={page} next={query.data.temProxima} onChange={setPage} />}
    </>}
  </>
}

function SelectedCompany() {
  return <span className="selected-company"><CircleCheck size={16} aria-hidden /> Empresa selecionada</span>
}

function CompanyForm({ company, onSaved }: { company?: Company; onSaved: (company: Company) => void }) {
  const { user, http } = useSession()
  const cache = useQueryClient()
  const command = useCommand()
  const blocked = useCooldown(command.retryAt)
  const userId = user!.usuarioId
  return <section className="card form-card">
    {command.error != null && <ErrorState error={command.error} />}
    <form className="form" aria-busy={command.pending} onSubmit={event => void command.run(event, async values => {
      const data: CompanyData = {
        razaoSocial: readField(values, 'razaoSocial').trim(),
        nomeFantasia: readField(values, 'nomeFantasia').trim() || null,
        cnpj: readField(values, 'cnpj').trim() || null,
      }
      const saved = company
        ? await http.request<Company>(companyPath(company.id), { method: 'PATCH', body: data })
        : await http.request<Company>('/empresas', { method: 'POST', body: { ...data, inicioEscrituracao: readField(values, 'inicioEscrituracao') } })
      if (cache.getQueryData<{ usuarioId: string }>(['session'])?.usuarioId !== userId) return
      await refreshCompany(cache, userId, saved)
      onSaved(saved)
    })}>
      <Input name="razaoSocial" label="Razão social" hint="Nome oficial da empresa." defaultValue={company?.razaoSocial} required error={command.fields.razaoSocial} />
      <Input name="nomeFantasia" label="Nome fantasia (opcional)" hint="Nome pelo qual a empresa é conhecida." defaultValue={company?.nomeFantasia ?? ''} error={command.fields.nomeFantasia} />
      <Input name="cnpj" label="CNPJ (opcional)" hint="Informe os 14 dígitos, sem pontos ou barras." inputMode="numeric" pattern="[0-9]{14}" defaultValue={company?.cnpj ?? ''} error={command.fields.cnpj} />
      {!company && <Input name="inicioEscrituracao" label="Início da escrituração" type="month" min="1900-01" max="9999-12" required
        hint="Escolha o mês e o ano da primeira competência. O SysFati cria o exercício, as competências a partir desse mês e o plano de contas." error={command.fields.inicioEscrituracao} />}
      <div className="actions">
        <Button type="submit" disabled={command.pending || blocked > 0}>{command.pending ? 'Salvando…' : company ? 'Salvar alterações' : 'Cadastrar empresa'}</Button>
        <ActionLink secondary to={company ? companyPath(company.id) : '/empresas'}>Cancelar</ActionLink>
      </div>
    </form>
  </section>
}

export function NewCompanyPage() {
  const { select } = useCompanyContext()
  const navigate = useNavigate()
  return <>
    <PageHeader title="Nova empresa" description="Informe os dados cadastrais e a primeira competência contábil." parent={parent} />
    <CompanyForm onSaved={company => {
      select({ companyId: company.id })
      navigate('/relatorios?tipo=diario', { replace: true, state: { notice: 'Empresa cadastrada.' } })
    }} />
  </>
}

export function CompanyDetailPage({ edit = false }: { edit?: boolean }) {
  const { id = '' } = useParams()
  const { user, http } = useSession()
  const cache = useQueryClient()
  const context = useCompanyContext()
  const navigate = useNavigate()
  const location = useLocation()
  const [dialog, setDialog] = useState(false)
  const [notice, setNotice] = useState('')
  const userId = user!.usuarioId
  const key = companyKey(userId, id)
  const query = useQuery({ queryKey: key, queryFn: ({ signal }) => http.request<Company>(companyPath(id), { signal }) })
  const company = query.data
  const title = edit ? 'Editar empresa' : company?.razaoSocial ?? 'Dados da empresa'
  return <>
    <PageHeader title={title} parent={parent} description={!edit ? company?.nomeFantasia ?? undefined : undefined}
      action={!edit && company?.ativa ? <ActionLink secondary to={companyPath(id) + '/editar'}>Editar dados</ActionLink> : undefined} />
    {query.isPending && <Loading label="Carregando cadastro…" />}
    {query.isError && <ErrorState error={query.error} retry={() => void query.refetch()} />}
    {!query.isError && company && (edit && company.ativa
      ? <CompanyForm key={id} company={company} onSaved={() => navigate(companyPath(id), { replace: true, state: { saved: true } })} />
      : <>
        {(notice || location.state?.saved) && <Alert tone="success">{notice || 'Dados da empresa atualizados.'}</Alert>}
        {edit && <Alert tone="warning">Reative a empresa para editar o cadastro.</Alert>}
        <section className="card account-card">
          <h2>Cadastro empresarial</h2>
          <dl className="facts">
            <div><dt>Razão social</dt><dd>{company.razaoSocial}</dd></div>
            <div><dt>Nome fantasia</dt><dd>{company.nomeFantasia ?? '—'}</dd></div>
            <div><dt>CNPJ</dt><dd>{company.cnpj ?? '—'}</dd></div>
            <div><dt>Situação</dt><dd><Status active={company.ativa} /></dd></div>
            {!company.ativa && <div><dt>Motivo do arquivamento</dt><dd>{company.motivoArquivamento ?? '—'}</dd></div>}
          </dl>
          <div className="actions">
            {context.company?.id === id ? <SelectedCompany />
              : <Button onClick={() => { context.select({ companyId: id }); navigate('/relatorios?tipo=diario') }}>Selecionar empresa</Button>}
            <Button variant="secondary" onClick={() => setDialog(true)}>{company.ativa ? 'Arquivar empresa' : 'Reativar empresa'}</Button>
          </div>
        </section>
        {dialog && <CompanyStatusDialog company={company} onClose={() => setDialog(false)} onSaved={async saved => {
          if (cache.getQueryData<{ usuarioId: string }>(['session'])?.usuarioId !== userId) return
          await refreshCompany(cache, userId, saved)
          setDialog(false)
          setNotice(saved.ativa ? 'Empresa reativada.' : 'Empresa arquivada. O histórico permanece disponível.')
        }} />}
      </>)}
  </>
}

function CompanyStatusDialog({ company, onClose, onSaved }: { company: Company; onClose: () => void; onSaved: (company: Company) => Promise<void> }) {
  const { http } = useSession()
  const command = useCommand()
  const blocked = useCooldown(command.retryAt)
  const label = company.ativa ? 'Arquivar empresa' : 'Reativar empresa'
  return <Dialog title={label} onClose={onClose} busy={command.pending}>
    <p>{company.ativa
      ? 'O arquivamento impede alterações, mas mantém o cadastro e o calendário disponíveis para consulta.'
      : 'A reativação permite voltar a editar o cadastro e operar nos períodos permitidos.'}</p>
    <p><strong>{company.razaoSocial}</strong></p>
    {command.error != null && <ErrorState error={command.error} />}
    <form className="form" aria-busy={command.pending} onSubmit={event => void command.run(event, async values => {
      const saved = await http.request<Company>(companyPath(company.id) + (company.ativa ? '/arquivamento' : '/reativacao'), {
        method: 'POST', body: company.ativa ? { motivo: readField(values, 'motivo').trim() } : undefined,
      })
      await onSaved(saved)
    })}>
      {company.ativa && <Input label="Motivo" name="motivo" required error={command.fields.motivo} />}
      <div className="actions">
        <Button variant="secondary" onClick={onClose} disabled={command.pending}>Cancelar</Button>
        <Button variant={company.ativa ? 'danger' : 'primary'} type="submit" disabled={command.pending || blocked > 0}>
          {command.pending ? 'Processando…' : label}
        </Button>
      </div>
    </form>
  </Dialog>
}
