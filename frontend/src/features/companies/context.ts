import { createContext, useContext } from 'react'
import type { UseQueryResult } from '@tanstack/react-query'
import type { Company, FiscalYear, Period } from '../../types/api'

export const contextChangeEvent = 'sysfati:context-change'

export type ContextSelection = { companyId?: string; yearId?: string; periodId?: string }

export const companyPath = (id: string) => '/empresas/' + encodeURIComponent(id)
export const yearPath = (company: string, year: string) => companyPath(company) + '/exercicios/' + encodeURIComponent(year)
export const companyKey = (user: string, company: string) => ['private', user, 'company', company] as const
export const companiesKey = (user: string) => ['private', user, 'companies'] as const

export const CompanyContext = createContext<{
  companies: UseQueryResult<Company[]>
  company: Company | undefined
  years: UseQueryResult<FiscalYear[]>
  year: FiscalYear | undefined
  periods: UseQueryResult<Period[]>
  period: Period | undefined
  select: (selection: ContextSelection) => void
} | null>(null)

export function useCompanyContext() {
  const context = useContext(CompanyContext)
  if (!context) throw new Error('Contexto empresarial indisponível.')
  return context
}
