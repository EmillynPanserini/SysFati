export interface Identity {
  usuarioId: string
  nome: string
  email: string
}

export interface CompanyData {
  razaoSocial: string
  nomeFantasia: string | null
  cnpj: string | null
}

export interface Company extends CompanyData {
  id: string
  ativa: boolean
  arquivadaEm: string | null
  arquivadaPor: string | null
  motivoArquivamento: string | null
}

export interface Page<T> {
  pagina: number
  tamanho: number
  temProxima: boolean
  itens: T[]
}

interface CalendarRange {
  id: string
  ano: number
  inicio: string
  fim: string
}

export interface FiscalYear extends CalendarRange {
  empresaId: string
  exercicioOrigemId: string | null
  status: 'ABERTO' | 'ENCERRADO'
}

export interface Period extends CalendarRange {
  exercicioId: string
  mes: number
  status: 'ABERTO' | 'ENCERRADO'
}
