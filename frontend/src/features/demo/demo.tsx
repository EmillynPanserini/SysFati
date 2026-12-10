import { useQuery } from '@tanstack/react-query'
import { TriangleAlert } from 'lucide-react'
import { useSession } from '../auth/session'

export interface DemoInfo {
  ativo: boolean
  validadeHoras: number
  desenvolvedora: string
  github: string
}

/** Ligado só na build da demonstração (`VITE_SYSFATI_DEMO=1` no Dockerfile); a build normal nem faz a consulta. */
export const DEMO_BUILD = import.meta.env.VITE_SYSFATI_DEMO === '1'

/**
 * Informações do ambiente de demonstração. Duas travas: a build precisa ser a da demonstração e o endpoint só
 * existe no perfil `demo` do backend. Em qualquer outro caso o resultado é `null` e nada de demonstração aparece.
 */
export function useDemo(): DemoInfo | null {
  const { http } = useSession()
  const query = useQuery({
    queryKey: ['session', 'demo'],
    enabled: DEMO_BUILD,
    staleTime: Infinity,
    retry: false,
    queryFn: async ({ signal }) => {
      try {
        const info = await http.request<DemoInfo>('/auth/demo', { signal, mode: 'probe' })
        return info?.ativo === true ? info : null
      } catch {
        return null
      }
    },
  })
  return query.data ?? null
}

export function DemoBanner({ demo }: { demo: DemoInfo }) {
  return <div className="demo-banner" role="note" aria-label="Ambiente de demonstração">
    <TriangleAlert size={16} aria-hidden />
    <p>
      <strong>Ambiente de demonstração.</strong> Dados fictícios, apagados em {demo.validadeHoras} horas.
      Não insira dados pessoais nem contábeis reais.
    </p>
    <p className="demo-credit">
      Desenvolvido por {demo.desenvolvedora} ·{' '}
      <a href={demo.github} target="_blank" rel="noopener noreferrer">GitHub</a>
    </p>
  </div>
}
