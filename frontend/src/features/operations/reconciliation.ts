import { formatMoney } from '../../lib/decimal'
import { ApiError } from '../../lib/http'

const modules: Record<string, string> = {
  ESTOQUE: 'Estoque',
}

export const diagnostics: Record<string, string> = {
  DIVERGENCIA_OPERACIONAL: 'Divergência operacional',
  DIVERGENCIA_LANCAMENTO_MANUAL: 'Diferença explicada por lançamento manual',
  SALDO_PENDENTE_DE_IMPORTACAO: 'Saldo pendente de importação',
  CONCILIADO: 'Conciliado',
  SEM_NECESSIDADE_DE_CONTROLE: 'Sem necessidade de controle auxiliar',
}

export function closingErrorMessage(error: unknown) {
  if (!(error instanceof ApiError) || error.status !== 409 || error.code !== 'CONFLITO_ESTADO' ||
      !error.message.startsWith('Conciliação operacional com divergências: ')) return

  return error.message
    .replace(/\((ESTOQUE)\): ([A-Z_]+),/g,
      (match, module: string, code: string) =>
        Object.hasOwn(diagnostics, code) ? `(${modules[module]}): ${diagnostics[code]},` : match)
    .replace(/(, (?:contábil|operacional|diferença|pendente de importação) )(-?\d+(?:\.\d+)?)(?=[,;]|$)/g,
      (_match, label: string, value: string) => label + formatMoney(value))
}
