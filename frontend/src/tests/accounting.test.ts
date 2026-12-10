import { afterEach, expect, it, vi } from 'vitest'
import { createHttp } from '../lib/http'
import { formatMoney } from '../lib/decimal'
import { fromCents, openingReady, readAmount, totals } from '../features/accounting/model'
import type { LineInput } from '../features/accounting/types'

afterEach(() => vi.unstubAllGlobals())

it('preserva números contábeis Long já na leitura da resposta HTTP', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(
    String.raw`{"numero":9007199254740993,"ano":2026,"partidas":[{"numeroLancamento":9223372036854775807,"valor":"9007199254740993.01"}],"historico":"texto com \"numero\":9007199254740993","outro":{"numero":null,"n\u0075meroContabil":9007199254740995,"numeroLancamento":"texto","xnumero":42.5},"modeloVersao":1}`,
    { headers: { 'Content-Type': 'application/json' } },
  )))
  expect(await createHttp(vi.fn()).request('/recurso')).toEqual({
    numero: '9007199254740993', ano: 2026, modeloVersao: 1,
    partidas: [{ numeroLancamento: '9223372036854775807', valor: '9007199254740993.01' }],
    historico: 'texto com "numero":9007199254740993', outro: { numero: null, numeroContabil: '9007199254740995', numeroLancamento: 'texto', xnumero: 42.5 },
  })
})

it('totaliza centavos elevados exatamente e identifica desequilíbrio', () => {
  const lines: LineInput[] = [
    { contaId: 'a', tipo: 'DEBITO', valor: readAmount('90.071.992.547.409.931,01') },
    { contaId: 'b', tipo: 'CREDITO', valor: readAmount('90.071.992.547.409.931,00') },
  ]
  expect(totals(lines).balanced).toBe(false)
  expect(fromCents(totals(lines).difference)).toBe('0.01')
  expect(formatMoney(fromCents(totals(lines).debit))).toBe('R$\u00a090.071.992.547.409.931,01')
  lines.push({ contaId: 'c', tipo: 'CREDITO', valor: '0.01' })
  expect(totals(lines).balanced).toBe(true)
})

it('exige duas contas distintas e saldo equilibrado na abertura', () => {
  const deb: LineInput = { contaId: 'a', tipo: 'DEBITO', valor: '100.00' }
  const cred: LineInput = { contaId: 'b', tipo: 'CREDITO', valor: '100.00' }
  expect(openingReady([])).toBe(false)
  expect(openingReady([deb, { ...cred, contaId: 'a' }])).toBe(false)
  expect(openingReady([deb, { ...cred, valor: '99.99' }])).toBe(false)
  expect(openingReady([deb, cred])).toBe(true)
})

it('recusa decimais negativos, nulos, com escala ou precisão excedidas', () => {
  for (const input of ['-2,00', '0,00', '1,111', '100.000.000.000.000.000,00']) {
    expect(() => readAmount(input)).toThrow()
  }
})

it('aceita PDF com assinatura e nome do servidor e recusa respostas de erro ou arquivos inválidos', async () => {
  const fetch = vi.fn()
    .mockResolvedValueOnce(new Response('%PDF-1.7\n%%EOF', { headers: {
      'Content-Type': 'application/pdf', 'Content-Disposition': 'attachment; filename="sysfati-diario.pdf"',
    } }))
    .mockResolvedValueOnce(Response.json({ detail: 'Intervalo inválido.' }, { status: 422, headers: { 'Content-Type': 'application/problem+json' } }))
    .mockResolvedValueOnce(Response.json({ detail: 'Erro' }))
    .mockResolvedValueOnce(new Response('sem assinatura', { headers: { 'Content-Type': 'application/pdf' } }))
  vi.stubGlobal('fetch', fetch)
  const http = createHttp(vi.fn())
  await expect(http.request('/relatorio/pdf', { binary: true })).resolves.toMatchObject({ filename: 'sysfati-diario.pdf' })
  await expect(http.request('/relatorio/pdf', { binary: true })).rejects.toMatchObject({ status: 422, message: 'Intervalo inválido.' })
  await expect(http.request('/relatorio/pdf', { binary: true })).rejects.toThrow('não devolveu um PDF')
  await expect(http.request('/relatorio/pdf', { binary: true })).rejects.toThrow('não é um PDF válido')
})
