import type { EntryStatus, Origin, Side } from './types'

type Money = string

export interface Saldo { valor: Money; natureza?: 'DEVEDOR' | 'CREDOR' | 'ZERADO' }
export interface Saldos {
  saldoAnterior: Saldo
  totalDebitos: Money
  totalCreditos: Money
  saldoFinal: Saldo
}
interface Reference { id: string; exercicioId: string; numero: string }
export interface Diario {
  lancamentos: {
    referencia: Reference
    data: string
    historico: string
    origem: Origin
    status: EntryStatus
    original: Reference | null
    partidas: { id: string; codigoConta: string; nomeConta: string; tipo: Side; valor: Money; historico: string | null }[]
    totalDebitos: Money
    totalCreditos: Money
  }[]
  totalDebitos: Money
  totalCreditos: Money
}
export interface Razao {
  conta: { id: string; codigo: string; nome: string; natureza: string }
  movimentos: {
    partidaId: string; data: string; lancamentoId: string; numeroLancamento: string; historicoLancamento: string
    origem: Origin; status: EntryStatus; historicoPartida: string | null; tipo: Side; valor: Money; saldoAcumulado: Saldo
  }[]
  saldos: Saldos
}
interface ReportAccount {
  id: string
  codigo: string
  nome: string
  tipo: 'ANALITICA' | 'SINTETICA'
  contaPaiId: string | null
  ativa: boolean
  contaRedutora: boolean
}
export interface Balancete {
  linhas: { conta: ReportAccount; saldos: Saldos }[]
  totais: {
    saldoAnteriorDevedor: Money; saldoAnteriorCredor: Money; debitos: Money; creditos: Money
    saldoFinalDevedor: Money; saldoFinalCredor: Money
  }
  equilibrio: { saldoAnterior: boolean; movimentos: boolean; saldoFinal: boolean }
}
export interface Balanco {
  secoes: { classificacao: string; linhas: { conta: ReportAccount; saldoContabil: Money; valorApresentado: Money }[]; total: Money }[]
  ativo: Money
  passivo: Money
  patrimonioLiquidoEscriturado: Money
  resultadoNaoEncerrado: Money
  patrimonioLiquido: Money
  diferencaPatrimonial: Money
  equilibrado: boolean
}
interface DreValues { movimentosEconomicos: Money; aberturaImportada: Money; estornosDeAbertura: Money; acumuladoAteFim: Money }
export interface Dre {
  linhas: { rubrica: string; valores: DreValues; valorDemonstrado: Money }[]
  contas: { conta: ReportAccount; classificacao: string; valores: DreValues }[]
  dataAberturaComResultado: string | null
  historicoAnteriorAMigracaoSemDetalhamento: boolean
  incluiAberturaNoResultadoDoIntervalo: boolean
}
export interface Dfc {
  saldoInicial: Money; ajustesAbertura: Money; saldoFinal: Money; operacional: Money; investimento: Money; financiamento: Money; variacaoLiquida: Money; reconciliado: boolean
  fluxos: { lancamentoId: string; numero: string; data: string; historico: string; atividade: string; valor: Money }[]
  pendentes: { lancamentoId: string; numero: string; historico: string; variacao: Money }[]
}
export type Reports = { diario: Diario; razao: Razao | { contas: Razao[] }; balancete: Balancete; bp: Balanco; dre: Dre; dfc: Dfc }
