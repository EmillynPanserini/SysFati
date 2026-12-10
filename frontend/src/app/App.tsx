import { Navigate, Route, Routes, useLocation } from 'react-router'
import { AccountPage, AuthPage } from '../features/auth/AuthPages'
import { useSession } from '../features/auth/session'
import { CompanyProvider } from '../features/companies/CompanyProvider'
import { CompaniesPage, CompanyDetailPage, NewCompanyPage } from '../features/companies/CompanyPages'
import { Overview } from '../features/companies/Overview'
import { ActionLink, EmptyState } from '../components/ui'
import { PlanPage } from '../features/accounting/PlanPage'
import { EntriesPage } from '../features/accounting/EntriesPage'
import { EntryFormPage } from '../features/accounting/EntryForms'
import { EntryDetailPage } from '../features/accounting/EntryDetailPage'
import { ReportsPage } from '../features/accounting/ReportsPage'
import { StockOpeningPage, StockPage } from '../features/operations/StockPage'
import { OpenEntryRoute } from '../features/accounting/OpenEntryRoute'
import { ClosingPage } from '../features/operations/ClosingPage'
import { AuditPage } from '../features/operations/AuditPage'
import { OperationalRoute } from '../features/operations/shared'
import { AppShell } from '../layouts/AppShell'

function Protected() {
  const { user } = useSession()
  const location = useLocation()
  return user
    ? <CompanyProvider key={user.usuarioId}><AppShell /></CompanyProvider>
    : <Navigate replace to="/login" state={{ from: location.pathname }} />
}

export function App() {
  return <Routes>
    <Route path="/login" element={<AuthPage key="login" />} />
    <Route path="/cadastro" element={<AuthPage key="register" register />} />
    <Route element={<Protected />}>
      <Route index element={<Overview />} />
      <Route path="/empresas" element={<CompaniesPage />} />
      <Route path="/empresas/nova" element={<NewCompanyPage />} />
      <Route path="/empresas/:id" element={<CompanyDetailPage key="details" />} />
      <Route path="/empresas/:id/editar" element={<CompanyDetailPage key="edit" edit />} />
      <Route path="/plano-contas" element={<PlanPage />} />
      <Route path="/lancamentos" element={<EntriesPage />} />
      <Route path="/lancamentos/novo" element={<OpenEntryRoute />} />
      <Route path="/lancamentos/:empresaId/:id" element={<EntryDetailPage />} />
      <Route path="/lancamentos/:empresaId/:id/estornar" element={<EntryDetailPage reversal />} />
      <Route path="/saldos-iniciais" element={<EntryFormPage opening />} />
      <Route path="/relatorios" element={<ReportsPage />} />
      <Route element={<OperationalRoute />}>
        <Route path="/estoque" element={<StockPage />} />
        <Route path="/estoque/produtos" element={<StockPage />} />
        <Route path="/estoque/movimentos" element={<StockPage view="movements" />} />
        <Route path="/estoque/peps" element={<StockPage view="peps" />} />
        <Route path="/estoque/posicao" element={<StockPage view="position" />} />
        <Route path="/estoque/produtos/:id" element={<StockPage />} />
        <Route path="/estoque/inicial" element={<StockOpeningPage />} />
        <Route path="/fechamento" element={<ClosingPage />} />
      </Route>
      <Route path="/auditoria" element={<AuditPage />} />
      <Route path="/auditoria/pessoal" element={<AuditPage personal />} />
      <Route path="/conta" element={<AccountPage />} />
      <Route path="*" element={<EmptyState title="Página indisponível"><ActionLink to="/">Voltar à visão geral</ActionLink></EmptyState>} />
    </Route>
  </Routes>
}
