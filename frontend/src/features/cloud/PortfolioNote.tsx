/** Ligado só na build hospedada (`VITE_SYSFATI_CLOUD=1` no Dockerfile); a build local não exibe nada. */
export const CLOUD_BUILD = import.meta.env.VITE_SYSFATI_CLOUD === '1'

export const GITHUB = 'https://github.com/EmillynPanserini'

/** Aviso discreto da versão de portfólio, com o crédito à desenvolvedora. */
export function PortfolioNote() {
  if (!CLOUD_BUILD) return null
  return <footer className="portfolio-note">
    <p>Versão de portfólio: não utilize para dados contábeis reais. Não há recuperação de senha.</p>
    <p>Desenvolvido por Emillyn Panserini · <a href={GITHUB} target="_blank" rel="noopener noreferrer">GitHub</a></p>
  </footer>
}
