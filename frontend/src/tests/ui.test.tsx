import { cleanup, render } from '@testing-library/react'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { ErrorState } from '../components/ui'
import { ApiError } from '../lib/http'

const scroll = vi.fn()
beforeEach(() => {
  scroll.mockClear()
  Element.prototype.scrollIntoView = scroll
})
afterEach(cleanup)

it('leva o modal até cada erro novo, para que a mensagem não fique fora da área visível', () => {
  const first = new Error('primeiro')
  const view = render(<dialog open><p>Formulário longo</p><ErrorState error={first} message="Competência fechada." /></dialog>)
  expect(scroll).toHaveBeenCalledTimes(1)
  expect(scroll).toHaveBeenCalledWith({ block: 'nearest' })
  expect(scroll.mock.contexts[0]).toBe(view.getByRole('alert'))
  view.rerender(<dialog open><p>Formulário longo</p><ErrorState error={first} message="Competência fechada." /></dialog>)
  expect(scroll).toHaveBeenCalledTimes(1)
  view.rerender(<dialog open><p>Formulário longo</p><ErrorState error={new Error('segundo')} message="Competência fechada." /></dialog>)
  expect(scroll).toHaveBeenCalledTimes(2)
})

it('não rola a página quando o erro está fora de um modal', () => {
  render(<main><ErrorState error={new ApiError(422, { detail: 'Dados inválidos.' })} /></main>)
  expect(scroll).not.toHaveBeenCalled()
})
