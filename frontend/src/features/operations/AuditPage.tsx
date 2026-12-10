import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { ActionLink, Alert, Button, DataTable, EmptyState, Input, PageHeader, Pagination, Select } from '../../components/ui'
import { readField } from '../../hooks/use-command'
import { useSession } from '../auth/session'
import { useCompanyContext, companyPath } from '../companies/context'
import { params } from '../accounting/model'
import { ContextRequired } from '../accounting/Controls'
import { QueryContent } from './shared'
import type { AuditDetails, AuditPage as AuditResult } from './types'

const actions: Record<string, string> = {
  CADASTRAR_USUARIO: 'Cadastro de usuário',
  LOGIN_SUCESSO: 'Entrada na conta',
  LOGOUT: 'Saída da conta',
  ALTERAR_SENHA: 'Alteração de senha',
  ARQUIVAR_EMPRESA: 'Arquivamento de empresa',
  REATIVAR_EMPRESA: 'Reativação de empresa',
  CRIAR_EXERCICIO: 'Criação de exercício',
  CRIAR_RASCUNHO_MANUAL: 'Criação de rascunho manual',
  CRIAR_RASCUNHO_ESTORNO: 'Criação de rascunho de estorno',
  CANCELAR_RASCUNHO_MANUAL: 'Cancelamento de rascunho manual',
  CANCELAR_RASCUNHO_ESTORNO: 'Cancelamento de rascunho de estorno',
  REGISTRAR_SALDOS_INICIAIS: 'Registro de saldos iniciais',
  ENCERRAR_PERIODO: 'Encerramento de competência',
  ENCERRAR_EXERCICIO: 'Encerramento de exercício',
  TRANSPORTAR_SALDOS: 'Transporte de saldos',
  COMPRA: 'Registro de compra',
  VENDA: 'Registro de venda',
  IMPORTAR_SALDO_INICIAL: 'Importação de saldo inicial',
  CADASTRAR_PRODUTO: 'Cadastro de produto',
  ALTERAR_ATIVIDADE_PRODUTO: 'Alteração da atividade de produto',
  ESTORNAR: 'Estorno operacional',
  REMOVER_PARTIDA: 'Remoção de partida',
  INCLUIR_PARTIDA: 'Inclusão de partida',
}

const entities: Record<string, string> = {
  USUARIO: 'Usuário',
  EMPRESA: 'Empresa',
  PLANO_CONTAS: 'Plano de contas',
  EXERCICIO_CONTABIL: 'Exercício contábil',
  PERIODO_CONTABIL: 'Competência',
  LANCAMENTO_CONTABIL: 'Lançamento contábil',
  PARTIDA_CONTABIL: 'Partida contábil',
  produto_estoque: 'Produto de estoque',
  movimento_estoque: 'Movimento de estoque',
  ativo_patrimonial: 'Bem patrimonial',
  apropriacao_depreciacao: 'Apropriação de depreciação',
}

export function AuditPage({ personal = false }: { personal?: boolean }) {
  const context = useCompanyContext()
  return <>
    <PageHeader title={personal ? 'Histórico pessoal' : 'Auditoria empresarial'}
      description="Consulte eventos registrados pelo SysFati. Operações anteriores à trilha correspondente podem não ter evento."
      action={<ActionLink secondary to={personal ? '/auditoria' : '/auditoria/pessoal'}>{personal ? 'Auditoria empresarial' : 'Histórico pessoal'}</ActionLink>} />
    {personal || context.company ? <AuditList key={personal ? 'personal' : context.company?.id} personal={personal} /> : <ContextRequired />}
  </>
}

const dateTime = new Intl.DateTimeFormat('pt-BR', { dateStyle: 'short', timeStyle: 'short' })

function AuditList({ personal }: { personal: boolean }) {
  const { user, http } = useSession()
  const { company, companies } = useCompanyContext()
  const options = companies.data ?? []
  const [filters, setFilters] = useState<Record<string, string>>({})
  const [page, setPage] = useState(0)
  const [error, setError] = useState('')
  const path = personal ? '/auditoria/pessoal' : companyPath(company!.id) + '/auditoria'
  const query = useQuery({
    queryKey: ['private', user!.usuarioId, 'audit', path, filters, page],
    queryFn: ({ signal }) => http.request<AuditResult>(path + params({ ...filters, pagina: String(page), tamanho: '20' }), { signal }),
  })
  return <>
    <form className="card account-filters" onSubmit={event => {
      event.preventDefault()
      const data = new FormData(event.currentTarget)
      const inicio = readField(data, 'inicio')
      const fim = readField(data, 'fim')
      if (inicio && fim && new Date(inicio) > new Date(fim)) { setError('O início deve ser anterior ou igual ao fim.'); return }
      setError('')
      setPage(0)
      setFilters({
        inicio: inicio ? new Date(inicio).toISOString() : '', fim: fim ? new Date(fim).toISOString() : '',
        acao: readField(data, 'acao').trim(), entidade: readField(data, 'entidade').trim(),
        entidadeId: readField(data, 'entidadeId').trim(), ...(personal ? { empresaId: readField(data, 'empresaId') } : {}),
      })
    }}>
      {personal && <Select label="Empresa do histórico" name="empresaId"><option value="">Todas as empresas</option>
        {options.map(item => <option key={item.id} value={item.id}>{item.razaoSocial}</option>)}</Select>}
      <div className="account-two"><Input label="Início (horário local)" name="inicio" type="datetime-local" />
        <Input label="Fim (horário local)" name="fim" type="datetime-local" /></div>
      <div className="account-two">
        <Input label="Código da ação" name="acao" list="audit-actions" maxLength={40}
          hint="Use uma sugestão ou informe o código exato da operação." />
        <datalist id="audit-actions">{Object.entries(actions).map(([code, label]) => <option key={code} value={code}>{label}</option>)}</datalist>
        <Input label="Código da entidade" name="entidade" list="audit-entities" maxLength={80}
          hint="Use uma sugestão ou informe o código exato do tipo de registro." />
        <datalist id="audit-entities">{Object.entries(entities).map(([code, label]) => <option key={code} value={code}>{label}</option>)}</datalist>
      </div>
      <Input label="Referência da entidade (UUID)" name="entidadeId"
        pattern="[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}" />
      {error && <Alert tone="error">{error}</Alert>}
      <div><Button type="submit">Aplicar filtros</Button></div>
    </form>
    <QueryContent query={query}>{data => <>
      {data.eventos.length ? <DataTable label="Eventos de auditoria" headers={['Momento', 'Responsável', 'Operação', 'Entidade e referência', 'Empresa']}>
        {data.eventos.map(event => <tr key={event.id}>
          <td><time dateTime={event.ocorridoEm}>{dateTime.format(new Date(event.ocorridoEm))}</time></td>
          <td>{event.usuarioId === user?.usuarioId ? user.nome : event.usuarioId}</td>
          <th scope="row">{actions[event.acao] ?? event.acao}{actions[event.acao] && <small>{event.acao}</small>}</th>
          <td>{entities[event.entidade] ?? event.entidade}
            {entities[event.entidade] && <small>{event.entidade}</small>}
            <small className="audit-reference">{event.entidadeId}</small>
            {(event.anteriores || event.novos) && <details><summary>Ver detalhes</summary>
              {event.anteriores && <AuditFields label="Antes" detail={event.anteriores} />}
              {event.novos && <AuditFields label="Depois" detail={event.novos} />}
            </details>}</td>
          <td>{options.find(item => item.id === event.empresaId)?.razaoSocial ?? event.empresaId ?? 'Sem empresa'}</td>
        </tr>)}
      </DataTable> : <EmptyState title="Nenhum evento no recorte" />}
      {(page > 0 || data.temProxima) && <Pagination page={page} next={data.temProxima} onChange={setPage} />}
    </>}</QueryContent>
  </>
}

function AuditFields({ label, detail }: { label: string; detail: AuditDetails }) {
  function fields(values: Record<string, string>) {
    return <dl className="audit-fields">{Object.entries(values).map(([name, value]) =>
      <div key={name}><dt>{name}</dt><dd>{value}</dd></div>)}</dl>
  }
  return <section className="audit-detail"><h2>{label}</h2>
    {fields(detail.campos)}
    {detail.competencias.length > 0 && <><p>Competências</p>{detail.competencias.map((item, index) => <div key={index}>{fields(item)}</div>)}</>}
    {!!detail.partidas?.length && <><p>Partidas disponíveis</p>{detail.partidas.map((item, index) => <div key={index}>{fields(item)}</div>)}</>}
  </section>
}
