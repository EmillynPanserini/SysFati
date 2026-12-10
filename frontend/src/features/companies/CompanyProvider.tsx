import { useState } from 'react'
import type { ReactNode } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useSession } from '../auth/session'
import { CompanyContext, companiesKey, companyKey, companyPath, yearPath } from './context'
import { contextChangeEvent, type ContextSelection } from './context'
import type { Company, FiscalYear, Page, Period } from '../../types/api'

async function collectPages<T>(read: (page: number) => Promise<Page<T>>) {
  const results: T[] = []
  for (let page = 0; ; page++) {
    const response = await read(page)
    results.push(...response.itens)
    if (!response.temProxima) return results
  }
}

export function CompanyProvider({ children }: { children: ReactNode }) {
  const { user, http } = useSession()
  const userId = user!.usuarioId
  const [selection, setSelection] = useState<ContextSelection>({})
  const companies = useQuery({
    queryKey: [...companiesKey(userId), 'selector'],
    queryFn: ({ signal }) => collectPages(page => http.request<Page<Company>>(`/empresas?pagina=${page}&tamanho=100`, { signal })),
  })
  const company = companies.data?.find(item => item.id === selection.companyId)
    ?? companies.data?.find(item => item.ativa) ?? companies.data?.[0]
  const companyId = company?.id ?? ''
  const years = useQuery({
    queryKey: [...companyKey(userId, companyId), 'years'],
    enabled: !!companyId,
    queryFn: ({ signal }) => collectPages(page => http.request<Page<FiscalYear>>(
      `${companyPath(companyId)}/exercicios?pagina=${page}&tamanho=100`, { signal })),
  })
  const year = years.data?.find(item => item.id === selection.yearId)
    ?? years.data?.findLast(item => item.status === 'ABERTO') ?? years.data?.at(-1)
  const yearId = year?.id ?? ''
  const periods = useQuery({
    queryKey: [...companyKey(userId, companyId), 'years', yearId, 'periods'],
    enabled: !!yearId,
    queryFn: ({ signal }) => http.request<Period[]>(yearPath(companyId, yearId) + '/periodos', { signal }),
  })
  const period = periods.data?.find(item => item.id === selection.periodId)
    ?? periods.data?.find(item => item.status === 'ABERTO') ?? periods.data?.[0]

  function select(next: ContextSelection) {
    if (window.dispatchEvent(new Event(contextChangeEvent, { cancelable: true }))) setSelection(next)
  }

  return <CompanyContext.Provider value={{ companies, company, years, year, periods, period, select }}>{children}</CompanyContext.Provider>
}
