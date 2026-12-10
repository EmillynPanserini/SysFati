import { cleanup, render, screen } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'

afterEach(() => { cleanup(); vi.unstubAllEnvs(); vi.resetModules() })

it('build local não exibe o aviso de portfólio', async () => {
  const { PortfolioNote, CLOUD_BUILD } = await import('../features/cloud/PortfolioNote')
  expect(CLOUD_BUILD).toBe(false)
  const { container } = render(<PortfolioNote />)
  expect(container.textContent).toBe('')
})

it('build hospedada exibe aviso discreto e crédito com link seguro', async () => {
  vi.stubEnv('VITE_SYSFATI_CLOUD', '1')
  const { PortfolioNote } = await import('../features/cloud/PortfolioNote')
  render(<PortfolioNote />)
  const nota = screen.getByRole('contentinfo')
  expect(nota.textContent).toContain('Versão de portfólio: não utilize para dados contábeis reais.')
  expect(nota.textContent).toContain('Não há recuperação de senha.')
  expect(nota.textContent).toContain('Desenvolvido por Emillyn Panserini')
  const link = screen.getByRole('link', { name: 'GitHub' })
  expect(link.getAttribute('href')).toBe('https://github.com/EmillynPanserini')
  expect(link.getAttribute('rel')).toBe('noopener noreferrer')
})
