import { describe, expect, it } from 'vitest'
import { formatDecimal, formatMoney, normalizeDecimal } from '../lib/decimal'
import { localDate } from '../lib/calendar'

describe('valores contábeis em pt-BR', () => {
  it('preserva centavos acima da faixa segura do JavaScript', () => {
    expect(formatMoney('9007199254740993.01')).toBe('R$\u00a09.007.199.254.740.993,01')
  })

  it('preserva sinais, escalas e a distinção entre zero e ausência', () => {
    expect(normalizeDecimal('-0,004502', 6)).toBe('-0.004502')
    expect(formatDecimal('-0.004502')).toBe('-0,004502')
    expect(formatMoney('-22.2')).toBe('−R$\u00a022,20')
    expect(formatMoney('0')).toBe('R$\u00a00,00')
    expect(formatMoney(null)).toBe('—')
  })

  it('normaliza agrupamentos e rejeita ambiguidade ou escala excedida', () => {
    expect(normalizeDecimal('1.234.567,08', 2)).toBe('1234567.08')
    expect(() => normalizeDecimal('1.23', 2)).toThrow()
    expect(() => normalizeDecimal('1,001', 2)).toThrow()
  })

  it('preserva o dia do calendário', () => {
    expect(localDate('2025-01-01')).toBe('01/01/2025')
  })
})
