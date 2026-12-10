export function localDate(value: string) {
  return value.split('-').reverse().join('/')
}

const months = ['Janeiro', 'Fevereiro', 'Março', 'Abril', 'Maio', 'Junho', 'Julho', 'Agosto', 'Setembro', 'Outubro', 'Novembro', 'Dezembro']
export function monthName(month: number) {
  return months[month - 1] ?? ''
}
