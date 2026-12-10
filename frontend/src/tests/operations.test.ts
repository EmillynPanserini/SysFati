import { expect, it } from 'vitest'
import { readDecimal } from '../features/operations/shared'
import { parseApiJson } from '../lib/json'
import { ApiError } from '../lib/http'
import { closingErrorMessage } from '../features/operations/reconciliation'

it('formata somente a apresentação do bloqueio oficial por divergência', () => {
  const detail = 'Conciliação operacional com divergências: 1.1.03.001 Mercadorias (ESTOQUE): DIVERGENCIA_LANCAMENTO_MANUAL, contábil 1234.56, operacional 1400, diferença -165.44, pendente de importação 0'
  const error = new ApiError(409, { code: 'CONFLITO_ESTADO', detail })
  expect(closingErrorMessage(error)).toBe('Conciliação operacional com divergências: 1.1.03.001 Mercadorias (Estoque): Diferença explicada por lançamento manual, contábil R$\u00a01.234,56, operacional R$\u00a01.400,00, diferença −R$\u00a0165,44, pendente de importação R$\u00a00,00')
  expect(error.message).toBe(detail)
  expect(closingErrorMessage(new ApiError(409, { code: 'CONFLITO_ESTADO', detail: 'O período está fechado.' }))).toBeUndefined()
})

function decimal(value: string, scale: number, allowZero = false) {
  const data = new FormData()
  data.set('quantidade', value)
  return readDecimal(data, 'quantidade', scale, allowZero)
}

it('preserva quantidade em seis casas e custo unitário em oito casas', () => {
  expect(decimal('9.999.999.999.999,999999', 6)).toBe('9999999999999.999999')
  expect(decimal('12,12345678', 8)).toBe('12.12345678')
  expect(() => decimal('0,0000001', 6)).toThrow()
  expect(() => decimal('100.000.000.000,00000001', 8)).toThrow()
})

it('preserva zeros patrimoniais permitidos e recusa valores negativos', () => {
  expect(decimal('0,00', 2, true)).toBe('0.00')
  expect(() => decimal('0,00', 2)).toThrow()
  expect(() => decimal('-0,01', 2, true)).toThrow()
})

it('mantém números de operações e estornos exatos e preserva referência contábil nula', () => {
  const result = parseApiJson('{"numeroContabil":9223372036854775807,"reversao":{"numeroContabil":null},"apropriacoes":[{"numeroContabil":9007199254740993,"valor":"90.00"}]}')
  expect(result).toEqual({ numeroContabil: '9223372036854775807', reversao: { numeroContabil: null },
    apropriacoes: [{ numeroContabil: '9007199254740993', valor: '90.00' }] })
})
