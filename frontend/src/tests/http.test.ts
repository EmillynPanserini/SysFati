import { afterEach, describe, expect, it, vi } from 'vitest'
import { createHttp, retryTime } from '../lib/http'

afterEach(() => vi.unstubAllGlobals())

const csrf = () => Response.json({ token: 'ficticio', headerName: 'X-CSRF-TEST' })

describe('cliente HTTP', () => {
  it('obtém o CSRF, usa o cabeçalho indicado e renova após a troca da sessão', async () => {
    const fetch = vi.fn()
      .mockResolvedValueOnce(csrf()).mockResolvedValueOnce(Response.json({ nome: 'Teste' }))
      .mockResolvedValueOnce(csrf()).mockResolvedValueOnce(new Response(null, { status: 204 }))
    vi.stubGlobal('fetch', fetch)
    const http = createHttp(vi.fn())
    await http.request('/auth/login', { method: 'POST', body: { senha: ' espaços ' }, mode: 'public' })
    http.reset()
    await expect(http.request('/auth/logout', { method: 'POST' })).resolves.toBeUndefined()
    expect(fetch.mock.calls.map(call => call[0])).toEqual([
      '/api/v1/auth/csrf', '/api/v1/auth/login', '/api/v1/auth/csrf', '/api/v1/auth/logout',
    ])
    expect(fetch.mock.calls[1]?.[1].headers.get('X-CSRF-TEST')).toBe('ficticio')
    expect(fetch.mock.calls[1]?.[1]).toMatchObject({ credentials: 'same-origin', body: '{"senha":" espaços "}' })
  })

  it('preserva code, detalhes e campos em problemas de validação', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(Response.json({
      code: 'DADOS_INVALIDOS', detail: 'Confira o CNPJ.',
      fieldErrors: [{ field: 'cnpj', message: 'CNPJ inválido.' }],
    }, { status: 422, headers: { 'Content-Type': 'application/problem+json' } })))
    await expect(createHttp(vi.fn()).request('/empresas')).rejects.toMatchObject({
      status: 422, code: 'DADOS_INVALIDOS', message: 'Confira o CNPJ.',
      fields: [{ field: 'cnpj', message: 'CNPJ inválido.' }],
    })
  })

  it('preserva a sessão por senha atual incorreta, mas encerra em 401 privado', async () => {
    const expired = vi.fn()
    const fetch = vi.fn().mockResolvedValueOnce(csrf())
      .mockResolvedValueOnce(Response.json({ code: 'CREDENCIAIS_INVALIDAS' }, {
        status: 401, headers: { 'Content-Type': 'application/problem+json' },
      }))
      .mockResolvedValueOnce(new Response(null, { status: 401 }))
    vi.stubGlobal('fetch', fetch)
    const http = createHttp(expired)
    await expect(http.request('/auth/senha', { method: 'POST' })).rejects.toMatchObject({ status: 401 })
    expect(expired).not.toHaveBeenCalled()
    await expect(http.request('/empresas')).rejects.toMatchObject({ status: 401 })
    expect(expired).toHaveBeenCalledOnce()
  })

  it('verifica a sessão e descarta o token no 403 sem repetir a escrita', async () => {
    const fetch = vi.fn().mockResolvedValueOnce(csrf()).mockResolvedValueOnce(new Response(null, { status: 403 }))
      .mockResolvedValueOnce(Response.json({ nome: 'Teste' }))
      .mockResolvedValueOnce(csrf()).mockResolvedValueOnce(new Response(null, { status: 204 }))
    vi.stubGlobal('fetch', fetch)
    const http = createHttp(vi.fn())
    await expect(http.request('/empresas', { method: 'POST' })).rejects.toMatchObject({ status: 403 })
    expect(fetch.mock.calls.map(call => call[0])).toEqual(['/api/v1/auth/csrf', '/api/v1/empresas', '/api/v1/auth/me'])
    await http.request('/empresas', { method: 'POST' })
    expect(fetch.mock.calls[3]?.[0]).toBe('/api/v1/auth/csrf')
  })

  it('distingue falha de escrita incerta e não tenta novamente', async () => {
    const fetch = vi.fn().mockResolvedValueOnce(csrf()).mockRejectedValueOnce(new TypeError())
    vi.stubGlobal('fetch', fetch)
    await expect(createHttp(vi.fn()).request('/empresas', { method: 'POST' })).rejects.toThrow('Consulte o estado')
    expect(fetch).toHaveBeenCalledTimes(2)
  })

  it('interpreta Retry-After como data HTTP ou segundos', () => {
    expect(retryTime('30', 1000)).toBe(31000)
    expect(retryTime('Thu, 01 Jan 1970 00:00:30 GMT', 1000)).toBe(30000)
    expect(retryTime('invalido', 1000)).toBeUndefined()
  })
})
