import type { QueryClient } from '@tanstack/react-query'
import type { Company } from '../../types/api'
import { companiesKey, companyKey } from './context'

export async function refreshCompany(cache: QueryClient, userId: string, saved: Company) {
  if (cache.getQueryData<{ usuarioId: string }>(['session'])?.usuarioId !== userId) return
  const selector = [...companiesKey(userId), 'selector']
  await cache.cancelQueries({ queryKey: companiesKey(userId) })
  if (cache.getQueryData<{ usuarioId: string }>(['session'])?.usuarioId !== userId) return
  cache.setQueryData(companyKey(userId, saved.id), saved)
  cache.setQueryData<Company[]>(selector, current => {
    const companies = current ?? []
    return companies.some(company => company.id === saved.id)
      ? companies.map(company => company.id === saved.id ? saved : company)
      : [...companies, saved]
  })
  await cache.invalidateQueries({ queryKey: companiesKey(userId) })
}
