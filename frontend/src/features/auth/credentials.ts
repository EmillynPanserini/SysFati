import { ApiError } from '../../lib/http'

export const passwordHint = 'Use de 15 a 128 caracteres. Espaços fazem parte da senha.'

export function validatePassword(value: string, field: string, fresh: boolean) {
  const length = Array.from(value).length
  if (length < (fresh ? 15 : 1) || length > 128 || value.includes(String.fromCharCode(0)) || /[\uD800-\uDFFF]/u.test(value)) {
    throw new ApiError(422, { fieldErrors: [{ field, message: fresh ? passwordHint : 'Informe uma senha válida.' }] })
  }
}

export function validateEmail(value: string) {
  const at = value.lastIndexOf('@')
  if (value.length > 254 || at < 1 || at > 64 || !/^[!-~]+$/.test(value) || !value.slice(at + 1)) {
    throw new ApiError(422, { fieldErrors: [{ field: 'email', message: 'Informe um e-mail válido de até 254 caracteres.' }] })
  }
}
