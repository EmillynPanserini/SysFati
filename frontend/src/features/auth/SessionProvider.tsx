import { useState } from 'react'
import type { ReactNode } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { ApiError, createHttp } from '../../lib/http'
import type { Identity } from '../../types/api'
import { ErrorState, Loading, Logo } from '../../components/ui'
import { Session } from './session'

export function SessionProvider({ children }: { children: ReactNode }) {
  const cache = useQueryClient()
  const [notice, setNotice] = useState('')
  const [http] = useState(() => createHttp(() => end('Sua sessão expirou. Entre novamente.')))

  function replaceIdentity(user: Identity | null) {
    http.reset()
    // Remoção síncrona das consultas privadas e cancelamento dos seus sinais.
    cache.removeQueries({ predicate: query => query.queryKey[0] !== 'session' })
    cache.getMutationCache().clear()
    cache.setQueryData(['session'], user)
  }

  function end(message = '') {
    setNotice(message)
    replaceIdentity(null)
  }

  const identity = useQuery({
    queryKey: ['session'],
    staleTime: Infinity,
    queryFn: async ({ signal }) => {
      try {
        return await http.request<Identity>('/auth/me', { signal, mode: 'probe' })
      } catch (error) {
        if (error instanceof ApiError && error.status === 401) return null
        throw error
      }
    },
  })

  if (identity.isPending || identity.isError) return <main className="session-state">
    <Logo />
    {identity.isPending ? <Loading label="Verificando sua sessão…" /> :
      <ErrorState error={identity.error} retry={() => void identity.refetch()} />}
  </main>

  return <Session.Provider value={{
    user: identity.data, http, end, notice,
    start: user => { setNotice(''); replaceIdentity(user) },
  }}>{children}</Session.Provider>
}
