export interface ExcelFile { arquivo: string; nome: string }

export function saveExcel(file: ExcelFile) {
  const bytes = Uint8Array.from(atob(file.arquivo), char => char.charCodeAt(0))
  const blob = new Blob([bytes], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = /^[-a-z0-9]+\.xlsx$/i.test(file.nome) ? file.nome : 'sysfati.xlsx'
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

export async function encodeExcel(file: File) {
  if (!file.name.toLowerCase().endsWith('.xlsx') || file.size > 2_000_000) throw new Error('Selecione um XLSX de até 2 MB.')
  return new Promise<string>((resolve, reject) => {
    const reader = new FileReader()
    reader.onerror = () => reject(new Error('Não foi possível ler o arquivo.'))
    reader.onload = () => resolve(String(reader.result).split(',')[1] ?? '')
    reader.readAsDataURL(file)
  })
}
