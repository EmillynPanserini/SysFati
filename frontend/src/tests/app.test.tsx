import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterEach, expect, it, vi } from 'vitest'
import { App } from '../app/App'
import { SessionProvider } from '../features/auth/SessionProvider'

const identity = { usuarioId: 'user-a', nome: 'Pessoa de Teste', email: 'teste@example.test' }
const archived = { id: 'empresa-a', razaoSocial: 'Empresa Arquivada', nomeFantasia: null, cnpj: null, ativa: false }
const active = { ...archived, id: 'empresa-b', razaoSocial: 'Empresa Ativa', ativa: true }
const page = <T,>(...itens: T[]) => Response.json({ pagina: 0, tamanho: 100, temProxima: false, itens })

it('balancete inicial edita saldos e impede confirmar desequilíbrio ou decimal inválido', async () => {
  mount('/saldos-iniciais', url => {
    if (url.endsWith('/me')) return Response.json(identity)
    if (url.includes('/exercicios?')) return page({ id: 'ano', ano: 2026, inicio: '2026-01-01', fim: '2026-12-31', status: 'ABERTO' })
    if (url.endsWith('/periodos')) return Response.json([{ id: 'mes', ano: 2026, mes: 1, inicio: '2026-01-01', fim: '2026-01-31', status: 'ABERTO' }])
    if (url.includes('/lancamentos?')) return page()
    if (url.endsWith('/saldos-iniciais')) return Response.json({ permitida: true, motivo: '' })
    if (url.endsWith('/plano-contas')) return Response.json({ contas: [
      { id: 'a', codigo: '1', descricao: 'Caixa', tipo: 'ANALITICA', ativa: true },
      { id: 'b', codigo: '3', descricao: 'Capital', tipo: 'ANALITICA', ativa: true },
    ] })
    return page(active)
  })
  const user = userEvent.setup()
  await user.type(await screen.findByLabelText('Saldo devedor de 1'), '100,00')
  await user.type(screen.getByLabelText('Saldo credor de 3'), '100,00')
  expect(screen.queryByRole('button', { name: 'Adicionar saldo' })).toBeNull()
  const review = screen.getByRole('button', { name: 'Revisar abertura' }) as HTMLButtonElement
  expect(review.disabled).toBe(false)
  const amount = screen.getByLabelText('Saldo devedor de 1')
  await user.clear(amount)
  await user.type(amount, '99,99')
  expect(review.disabled).toBe(true)
  await user.clear(amount)
  await user.type(amount, '100,001')
  expect(review.disabled).toBe(true)
  expect(amount.getAttribute('aria-invalid')).toBe('true')
  await user.clear(amount)
  await user.type(amount, '100,00')
  expect(review.disabled).toBe(false)
})

afterEach(() => { cleanup(); vi.unstubAllGlobals() })

function mount(path: string, fetch: (url: string, request: RequestInit) => Response | Promise<Response>) {
  const cache = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const stub = vi.fn(async (url: string, options: RequestInit) => fetch(url, options))
  vi.stubGlobal('fetch', stub)
  const router = createMemoryRouter([{ path: '*', element: <SessionProvider><App /></SessionProvider> }], { initialEntries: [path] })
  render(<QueryClientProvider client={cache}><RouterProvider router={router} /></QueryClientProvider>)
  return { cache, stub }
}

it('protege rota privada e mantém falha de rede distinta da ausência de sessão', async () => {
  const { stub } = mount('/empresas', () => new Response(null, { status: 401 }))
  expect(await screen.findByRole('heading', { name: 'Entre na sua conta' })).toBeTruthy()
  expect(stub).toHaveBeenCalledTimes(1)
})

it('exibe carregamento e recuperação quando a consulta de sessão falha', async () => {
  mount('/empresas', async () => { throw new TypeError() })
  expect(screen.getByRole('status').textContent).toContain('Verificando sua sessão')
  expect((await screen.findByRole('alert')).textContent).toContain('Não foi possível conectar')
  expect(screen.getByRole('button', { name: 'Tentar novamente' })).toBeTruthy()
  expect(screen.queryByRole('heading', { name: 'Entre na sua conta' })).toBeNull()
})

it('valida senha nova por caracteres Unicode e envia um único cadastro enquanto pendente', async () => {
  let complete: (response: Response) => void = () => {}
  const pending = new Promise<Response>(resolve => { complete = resolve })
  const { stub } = mount('/cadastro', url => {
    if (url.endsWith('/me')) return new Response(null, { status: 401 })
    if (url.endsWith('/csrf')) return Response.json({ token: 'ficticio', headerName: 'X-CSRF' })
    return pending
  })
  const user = userEvent.setup()
  await user.type(await screen.findByLabelText('Nome'), 'Pessoa Teste')
  await user.type(screen.getByLabelText('E-mail'), identity.email)
  const password = screen.getByLabelText('Senha', { exact: true })
  await user.type(password, 'curta')
  const submit = screen.getByRole('button', { name: 'Criar conta' })
  await user.click(submit)
  expect(password.getAttribute('aria-invalid')).toBe('true')
  const valid = '  🔒abcdefghijklm '
  await user.clear(password)
  await user.type(password, valid)
  const form = submit.closest('form')!
  fireEvent.submit(form)
  fireEvent.submit(form)
  await waitFor(() => expect(stub.mock.calls.filter(([url]) => url.endsWith('/cadastro'))).toHaveLength(1))
  const request = stub.mock.calls.find(([url]) => url.endsWith('/cadastro'))?.[1]
  expect(JSON.parse(String(request?.body)).senha).toBe(valid)
  complete(Response.json(identity, { status: 201 }))
  expect(await screen.findByText(/Conta criada/)).toBeTruthy()
})

it('recupera a identidade e limpa dados privados no logout', async () => {
  const { cache } = mount('/conta', url => {
    if (url.endsWith('/me')) return Response.json(identity)
    if (url.endsWith('/csrf')) return Response.json({ token: 'ficticio', headerName: 'X-CSRF' })
    if (url.endsWith('/logout')) return new Response(null, { status: 204 })
    if (url.includes('/exercicios?')) return page()
    return page(active)
  })
  const user = userEvent.setup()
  await screen.findByRole('heading', { name: 'Minha conta' })
  await screen.findByRole('option', { name: active.razaoSocial })
  await user.click(screen.getByRole('button', { name: 'Sair da conta' }))
  expect(await screen.findByText('Você saiu da sua conta.')).toBeTruthy()
  expect(cache.getQueriesData({ queryKey: ['private'] })).toEqual([])
})

it('remove o calendário anterior imediatamente ao trocar para empresa arquivada', async () => {
  mount('/', url => {
    if (url.endsWith('/me')) return Response.json(identity)
    if (url.includes('/empresa-b/exercicios?')) return page({ id: 'ano-b', ano: 2026, inicio: '2026-01-01', fim: '2026-12-31', status: 'ABERTO', exercicioOrigemId: null })
    if (url.includes('/empresa-a/exercicios?')) return page({ id: 'ano-a', ano: 2025, inicio: '2025-01-01', fim: '2025-12-31', status: 'ENCERRADO' })
    if (url.includes('/ano-b/periodos')) return Response.json([{ id: 'per-b', ano: 2026, mes: 4, inicio: '2026-04-01', fim: '2026-04-30', status: 'ABERTO' }])
    if (url.includes('/ano-a/periodos')) return Response.json([{ id: 'per-a', ano: 2025, mes: 12, inicio: '2025-12-01', fim: '2025-12-31', status: 'ENCERRADO' }])
    if (url.includes('/relatorios/diario')) return Response.json({ lancamentos: [], totalDebitos: '0.00', totalCreditos: '0.00' })
    return page(active, archived)
  })
  await screen.findByText('Abril de 2026')
  await userEvent.selectOptions(screen.getByLabelText('Empresa'), archived.id)
  expect(screen.queryByText('Abril de 2026')).toBeNull()
  await waitFor(() => expect((screen.getByLabelText('Competência') as HTMLSelectElement).value).toBe('per-a'))
  expect((screen.getByLabelText('Exercício') as HTMLSelectElement).value).toBe('ano-a')
  expect(screen.getAllByRole('heading', { name: 'Livro Diário' }).length).toBeGreaterThan(0)
  expect(screen.queryByRole('button', { name: /Criar exercício/ })).toBeNull()
})

it('oferece uma única ação de cadastro no estado vazio', async () => {
  mount('/empresas', url => url.endsWith('/me') ? Response.json(identity) : page())
  const empty = await screen.findByRole('heading', { name: 'Nenhuma empresa cadastrada' })
  expect(within(empty.parentElement!).getByRole('link', { name: 'Nova empresa' }).getAttribute('href')).toBe('/empresas/nova')
  expect(screen.getAllByRole('link', { name: 'Nova empresa' })).toHaveLength(1)
})

it('seleciona empresa de página posterior e marca a seleção sem outro botão', async () => {
  const { stub } = mount('/empresas', url => {
    if (url.endsWith('/me')) return Response.json(identity)
    if (url.includes('/exercicios?')) return page()
    if (url.includes('pagina=0')) return Response.json({ pagina: 0, tamanho: 100, temProxima: true, itens: [active] })
    return Response.json({ pagina: 1, tamanho: 100, temProxima: false, itens: [archived] })
  })
  const picker = within(await screen.findByRole('region', { name: 'Contexto contábil' }))
  await picker.findByRole('option', { name: /Empresa Arquivada/ })
  const selectedRow = screen.getByRole('row', { name: /Empresa Ativa/ })
  expect(within(selectedRow).getByText('Empresa selecionada')).toBeTruthy()
  expect(within(selectedRow).queryByRole('button')).toBeNull()
  await userEvent.selectOptions(picker.getByLabelText('Empresa'), archived.id)
  expect(within(selectedRow).getByRole('button', { name: 'Selecionar Empresa Ativa' })).toBeTruthy()
  expect(stub.mock.calls.some(([url]) => url.endsWith('/empresas?pagina=1&tamanho=100'))).toBe(true)
})

it.each([
  { label: 'sem exercício', active: true, years: [], months: [], command: 'Criar exercício inicial' },
  { label: 'sucessor legado com janeiro ausente', active: true, years: [2025, 2026], months: [2], command: 'Completar competências' },
  { label: 'primeiro exercício iniciado em dezembro', active: true, years: [2026], months: [12], command: null },
  { label: 'empresa arquivada sem exercício', active: false, years: [], months: [], command: null },
])('condiciona a regularização de calendário para $label', async scenario => {
  mount('/', url => {
    if (url.endsWith('/me')) return Response.json(identity)
    if (url.includes('/exercicios?')) {
      return page(...scenario.years.map(ano => ({ id: 'ano-' + ano, ano, status: 'ABERTO', exercicioOrigemId: null })))
    }
    if (url.endsWith('/periodos')) {
      return Response.json(scenario.months.map(mes => ({ id: 'per-' + mes, ano: 2026, mes, inicio: '2026-02-01', fim: '2026-02-28', status: 'ABERTO' })))
    }
    return page({ ...active, ativa: scenario.active })
  })
  if (scenario.command) {
    expect(await screen.findByRole('button', { name: scenario.command })).toBeTruthy()
  } else {
    const marker = scenario.years.length ? 'Dezembro de 2026' : 'Esta empresa ainda não possui exercício cadastrado.'
    await screen.findByText(marker)
    expect(screen.queryByRole('button', { name: /Criar exercício inicial|Completar competências/ })).toBeNull()
  }
})
