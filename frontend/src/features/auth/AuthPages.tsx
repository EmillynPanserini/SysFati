import { Link, Navigate, useLocation, useNavigate } from 'react-router'
import { ArrowRight, LogOut } from 'lucide-react'
import { Alert, Button, ErrorState, Input, Logo, PageHeader, PasswordInput, useCooldown } from '../../components/ui'
import { readField, useCommand } from '../../hooks/use-command'
import { ApiError } from '../../lib/http'
import type { Identity } from '../../types/api'
import { passwordHint, validateEmail, validatePassword } from './credentials'
import { useSession } from './session'
import { DemoBanner, useDemo } from '../demo/demo'
import { PortfolioNote } from '../cloud/PortfolioNote'

export function AuthPage({ register = false }: { register?: boolean }) {
  const session = useSession()
  const command = useCommand()
  const navigate = useNavigate()
  const { state } = useLocation()
  const blocked = useCooldown(command.retryAt)
  const demo = useDemo()
  if (session.user) return <Navigate replace to={state?.from?.startsWith('/') && !state.from.startsWith('//') ? state.from : '/'} />

  if (demo) return <>
    <DemoBanner demo={demo} />
    <main className="auth-layout">
      <aside className="auth-brand" aria-label="Sistema Contábil SysFati">
        <Logo />
        <p className="brand-copy">Contabilidade<br />na prática.</p>
        <p className="brand-description">Ambiente de aprendizagem para organizar empresas e acompanhar seus registros contábeis.</p>
      </aside>
      <section className="auth-content">
        <div className="auth-panel">
          <h1>Conheça o SysFati</h1>
          <p className="muted">Você recebe uma conta temporária com uma empresa fictícia já escriturada: lançamentos,
            estoque PEPS, livros e demonstrações. A conta e os dados são apagados em {demo.validadeHoras} horas.</p>
          {session.notice && <Alert>{session.notice}</Alert>}
          {command.error != null && <ErrorState error={command.error} />}
          <form className="form" aria-busy={command.pending} onSubmit={event => void command.run(event, async () => {
            const user = await session.http.request<Identity>('/auth/demo', { method: 'POST', mode: 'public' })
            session.start(user)
          })}>
            <Button className="auth-submit" type="submit" disabled={command.pending || blocked > 0}>
              {command.pending ? 'Preparando a demonstração…' : 'Experimentar a demonstração'} <ArrowRight size={18} aria-hidden />
            </Button>
          </form>
          <p className="muted">Não insira dados pessoais nem contábeis reais.</p>
        </div>
      </section>
    </main>
  </>

  return <main className="auth-layout">
    <aside className="auth-brand" aria-label="Sistema Contábil SysFati">
      <Logo />
      <p className="brand-copy">Contabilidade<br />na prática.</p>
      <p className="brand-description">Ambiente de aprendizagem para organizar empresas e acompanhar seus registros contábeis.</p>
    </aside>
    <section className="auth-content">
      <div className="auth-panel">
        <h1>{register ? 'Crie sua conta' : 'Entre na sua conta'}</h1>
        <p className="muted">{register ? 'Preencha seus dados para começar a usar o SysFati.' : 'Acesse suas empresas e seu calendário contábil.'}</p>
        {session.notice && <Alert>{session.notice}</Alert>}
        {state?.registered && <Alert tone="success">Conta criada. Entre com o e-mail e a senha cadastrados.</Alert>}
        {command.error != null && <ErrorState error={command.error} />}
        <form className="form" aria-busy={command.pending} onSubmit={event => void command.run(event, async values => {
          const nome = readField(values, 'nome').trim()
          const email = readField(values, 'email').trim()
          const senha = readField(values, 'senha')
          if (register && (!nome || Array.from(nome).length > 150 || nome.includes('\0'))) {
            throw new ApiError(422, { fieldErrors: [{ field: 'nome', message: 'Informe um nome válido de até 150 caracteres.' }] })
          }
          validateEmail(email)
          validatePassword(senha, 'senha', register)
          if (register) {
            await session.http.request<Identity>('/auth/cadastro', { method: 'POST', body: { nome, email, senha }, mode: 'public' })
            navigate('/login', { replace: true, state: { registered: true, email, from: state?.from } })
          } else {
            const user = await session.http.request<Identity>('/auth/login', { method: 'POST', body: { email, senha }, mode: 'public' })
            session.start(user)
          }
        })}>
          {register && <Input label="Nome" name="nome" autoComplete="name" error={command.fields.nome} required />}
          <Input label="E-mail" name="email" type="email" autoComplete="username" error={command.fields.email}
            defaultValue={state?.email} required />
          <PasswordInput label="Senha" name="senha" required autoComplete={register ? 'new-password' : 'current-password'}
            hint={register ? passwordHint : undefined} error={command.fields.senha} />
          <Button className="auth-submit" type="submit" disabled={command.pending || blocked > 0}>
            {command.pending ? 'Enviando…' : register ? 'Criar conta' : 'Entrar'} <ArrowRight size={18} aria-hidden />
          </Button>
        </form>
        <p className="auth-switch">{register ? 'Já tem uma conta?' : 'Primeiro acesso?'}{' '}
          <Link to={register ? '/login' : '/cadastro'} state={{ from: state?.from }}>{register ? 'Entrar' : 'Criar conta'}</Link></p>
        <PortfolioNote />
      </div>
    </section>
  </main>
}

export function AccountPage() {
  const { user, http, end } = useSession()
  const password = useCommand()
  const logout = useCommand()
  const passwordWait = useCooldown(password.retryAt)
  const logoutWait = useCooldown(logout.retryAt)
  const pending = password.pending || logout.pending
  const demo = useDemo()

  return <>
    <PageHeader title="Minha conta" description="Consulte seus dados de acesso e gerencie sua sessão." />
    <section className="card account-card">
      <h2>Seus dados</h2>
      <dl className="facts"><div><dt>Nome</dt><dd>{user?.nome}</dd></div><div><dt>E-mail</dt><dd>{user?.email}</dd></div></dl>
      {logout.error != null && <ErrorState error={logout.error} />}
      <form onSubmit={event => void logout.run(event, async () => {
        await http.request<void>('/auth/logout', { method: 'POST' })
        end('Você saiu da sua conta.')
      })}><Button variant="secondary" type="submit" disabled={pending || logoutWait > 0}><LogOut size={16} aria-hidden />{logout.pending ? 'Saindo…' : 'Sair da conta'}</Button></form>
    </section>
    {demo ? <section className="card form-card">
      <h2>Conta temporária</h2>
      <p className="muted">Esta conta de demonstração não tem senha e será apagada, com todos os dados, em até {demo.validadeHoras} horas após a criação.</p>
    </section> : <section className="card form-card">
      <h2>Alterar senha</h2>
      <p className="muted">Após a alteração, entre novamente com a nova senha.</p>
      {password.error != null && <ErrorState error={password.error} />}
      <form className="form" aria-busy={password.pending} onSubmit={event => void password.run(event, async values => {
        const senhaAtual = readField(values, 'senhaAtual')
        const novaSenha = readField(values, 'novaSenha')
        validatePassword(senhaAtual, 'senhaAtual', false)
        validatePassword(novaSenha, 'novaSenha', true)
        await http.request<void>('/auth/senha', { method: 'POST', body: { senhaAtual, novaSenha } })
        end('Senha alterada. Entre com a nova senha.')
      })}>
        <PasswordInput name="senhaAtual" autoComplete="current-password" label="Senha atual" required error={password.fields.senhaAtual} />
        <PasswordInput name="novaSenha" autoComplete="new-password" label="Nova senha" required hint={passwordHint} error={password.fields.novaSenha} />
        <div><Button type="submit" disabled={pending || passwordWait > 0}>{password.pending ? 'Salvando…' : 'Salvar nova senha'}</Button></div>
      </form>
    </section>}
  </>
}
