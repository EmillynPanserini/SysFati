import { cleanup, render, screen } from '@testing-library/react'
import { afterEach, expect, it } from 'vitest'
import { DEMO_BUILD, DemoBanner } from '../features/demo/demo'

afterEach(cleanup)

const info = { ativo: true, validadeHoras: 24, desenvolvedora: 'Emillyn Panserini', github: 'https://github.com/EmillynPanserini' }

it('aviso da demonstração alerta sobre dados reais e identifica a desenvolvedora', () => {
  render(<DemoBanner demo={info} />)
  const aviso = screen.getByRole('note', { name: 'Ambiente de demonstração' })
  expect(aviso.textContent).toContain('Dados fictícios, apagados em 24 horas.')
  expect(aviso.textContent).toContain('Não insira dados pessoais nem contábeis reais.')
  expect(aviso.textContent).toContain('Desenvolvido por Emillyn Panserini')
  const github = screen.getByRole('link', { name: 'GitHub' })
  expect(github.getAttribute('href')).toBe('https://github.com/EmillynPanserini')
  expect(github.getAttribute('rel')).toBe('noopener noreferrer')
})

it('build normal não ativa recursos de demonstração', () => {
  expect(DEMO_BUILD).toBe(false)
})
