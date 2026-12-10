import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useSession } from '../auth/session'
import { companyKey, companyPath } from '../companies/context'
import type { Plan } from './types'

export const accountingKey = (userId: string, companyId: string) => [...companyKey(userId, companyId), 'accounting'] as const

export function useAccounting(companyId: string) {
  const { user, http } = useSession()
  const client = useQueryClient()
  const key = accountingKey(user!.usuarioId, companyId)
  const base = companyPath(companyId)
  function invalidate(deletedEntry?: string) {
    return client.invalidateQueries({
      queryKey: key,
      predicate: query => !deletedEntry || query.queryKey[key.length] !== 'entry'
        || query.queryKey[key.length + 1] !== deletedEntry,
    })
  }
  return { http, key, base, invalidate }
}

export function useOpeningEligibility(companyId: string, yearId: string, enabled: boolean) {
  const { http, key, base } = useAccounting(companyId)
  return useQuery({
    queryKey: [...key, 'opening-eligibility', yearId], enabled,
    queryFn: ({ signal }) => http.request<{ permitida: boolean; motivo: string }>(
      base + '/exercicios/' + yearId + '/saldos-iniciais', { signal }),
  })
}

export function usePlan(companyId: string) {
  const { http, key, base } = useAccounting(companyId)
  return useQuery({
    queryKey: [...key, 'plan'], enabled: !!companyId,
    queryFn: ({ signal }) => http.request<Plan>(base + '/plano-contas', { signal }),
  })
}
