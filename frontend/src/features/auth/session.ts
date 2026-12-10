import { createContext, useContext } from 'react'
import type { Identity } from '../../types/api'
import type { createHttp } from '../../lib/http'

export const Session = createContext<{
  user: Identity | null
  http: ReturnType<typeof createHttp>
  start: (user: Identity) => void
  end: (notice?: string) => void
  notice: string
} | null>(null)

export function useSession() {
  const session = useContext(Session)
  if (!session) throw new Error('Sessão indisponível.')
  return session
}
