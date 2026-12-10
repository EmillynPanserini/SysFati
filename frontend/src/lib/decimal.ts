const decimal = /^(-?)(\d+)(?:\.(\d+))?$/

/**
 * Dinheiro e quantidades trafegam como texto decimal, nunca como `number`: converte o formato brasileiro
 * ("1.234,56") para decimal canônico ("1234.56") sem arredondar; excesso de casas é erro, não truncamento.
 */
export function normalizeDecimal(input: string, scale: number): string {
  const value = input.trim()
  if (!/^-?(?:\d+|\d{1,3}(?:\.\d{3})+)(?:,\d+)?$/.test(value)) {
    throw new RangeError('Informe um decimal no formato brasileiro.')
  }
  const [integer = '', fraction = ''] = value.replaceAll('.', '').split(',')
  if (fraction.length > scale) throw new RangeError(`Use até ${scale} casas decimais.`)
  return (integer.startsWith('-') ? '-' : '') + BigInt(integer.replace('-', '')).toString() + (fraction ? '.' + fraction : '')
}

export function formatDecimal(value: string | null | undefined, minimum = 0): string {
  if (value == null) return '—'
  const match = decimal.exec(value)
  if (!match || !match[2]) throw new RangeError('Decimal inválido.')
  const [, sign, integer, fraction = ''] = match
  const whole = BigInt(integer).toLocaleString('pt-BR')
  const cents = fraction.padEnd(minimum, '0')
  return (sign || '') + whole + (cents ? ',' + cents : '')
}

export function formatMoney(value: string | null | undefined): string {
  if (value == null) return '—'
  const amount = formatDecimal(value, 2)
  return amount.startsWith('-') ? '−R$\u00a0' + amount.slice(1) : 'R$\u00a0' + amount
}
