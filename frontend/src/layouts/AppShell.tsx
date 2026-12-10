import { useLayoutEffect, useRef, useState } from 'react'
import { NavLink, Outlet, useLocation } from 'react-router'
import { Menu, UserRound } from 'lucide-react'
import { Button, Logo } from '../components/ui'
import { SimpleEntryDialog } from '../features/accounting/SimpleEntryDialog'
import { NewEntryContext } from '../features/accounting/entry-context'
import { useSession } from '../features/auth/session'
import { ContextPicker } from '../features/companies/Calendar'
import { useCompanyContext } from '../features/companies/context'
import { DemoBanner, useDemo } from '../features/demo/demo'
import { PortfolioNote } from '../features/cloud/PortfolioNote'

const groups = [
  ['Livros Contábeis', [['/relatorios?tipo=diario', 'Livro Diário'], ['/relatorios?tipo=razao', 'Livro Razão'], ['/lancamentos', 'Consultar lançamentos']]],
  ['Relatórios', [['/relatorios?tipo=balancete', 'Balancete de Verificação'], ['/relatorios?tipo=bp', 'Balanço Patrimonial'], ['/relatorios?tipo=dre', 'DRE'], ['/relatorios?tipo=dfc', 'DFC * Método Direto']]],
  ['Cadastros', [['/plano-contas', 'Plano de Contas'], ['/saldos-iniciais', 'Balancete Inicial']]],
  ['Estoque', [['/estoque/produtos', 'Produtos'], ['/estoque/movimentos', 'Entradas e Saídas'], ['/estoque/peps', 'Ficha PEPS'], ['/estoque/posicao', 'Posição de Estoque']]],
] as const

export function AppShell() {
  const { user } = useSession()
  const { company } = useCompanyContext()
  const location = useLocation()
  const main = useRef<HTMLElement>(null)
  const header = useRef<HTMLElement>(null)
  const opener = useRef<HTMLButtonElement>(null)
  const [menu, setMenu] = useState(false)
  const [entry, setEntry] = useState(false)
  const demo = useDemo()
  useLayoutEffect(() => {
    main.current?.focus()
    header.current?.querySelectorAll('details[open]').forEach(item => item.removeAttribute('open'))
  }, [location.key])

  return <NewEntryContext value={() => setEntry(true)}><div className="shell">
    <a className="skip" href="#conteudo">Pular para o conteúdo</a>
    {demo && <DemoBanner demo={demo} />}
    <header className="app-header" ref={header} onKeyDown={event => {
      if (event.key !== 'Escape') return
      const dropdown = (event.target as HTMLElement).closest('details')
      if (dropdown?.open) { dropdown.open = false; dropdown.querySelector('summary')?.focus() }
      else { setMenu(false); opener.current?.focus() }
    }}>
      <NavLink to="/" aria-label="SysFati — Início"><Logo surface="dark" /></NavLink>
      <button ref={opener} className="button button--icon navigation-toggle" aria-label="Abrir navegação"
        aria-expanded={menu} aria-controls="main-navigation" onClick={() => setMenu(!menu)}><Menu aria-hidden /></button>
      <nav id="main-navigation" aria-label="Navegação principal" data-expanded={menu}>
        <Button onClick={() => setEntry(true)}>Novo Lançamento</Button>
        {groups.map(([label, links]) => <details key={label} name="main-menu">
          <summary>{label}</summary>
          <ul>{links.map(([to, title]) => <li key={to}><NavLink to={to} onClick={() => setMenu(false)}>{title}</NavLink></li>)}</ul>
        </details>)}
        <NavLink to="/empresas" onClick={() => setMenu(false)}>Trocar Empresa</NavLink>
        <NavLink to="/conta" onClick={() => setMenu(false)}><UserRound size={16} aria-hidden />{user?.nome}</NavLink>
      </nav>
      <span className="header-company">{company?.razaoSocial ?? 'Selecione uma empresa'}</span>
    </header>
    {entry && <SimpleEntryDialog key={company?.id} onClose={() => setEntry(false)} />}
    <div className="workspace">
      <div className="workspace-inner">
        <ContextPicker />
        <main ref={main} id="conteudo" tabIndex={-1}><Outlet /></main>
      </div>
    </div>
    <PortfolioNote />
  </div></NewEntryContext>
}
