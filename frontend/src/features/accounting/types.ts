export type Side = 'DEBITO' | 'CREDITO'
export type EntryStatus = 'RASCUNHO' | 'CONFIRMADO' | 'ESTORNADO'
export type Origin = 'MANUAL' | 'ABERTURA' | 'ESTORNO' | 'ESTOQUE' | 'ENCERRAMENTO'

export interface Account {
  id: string
  codigo: string
  descricao: string
  tipo: 'SINTETICA' | 'ANALITICA'
  natureza: string
  grupo: string
  classificacaoBP: string | null
  classificacaoDRE: string | null
  contaPaiId: string | null
  redutora: boolean
  contaReduzidaId: string | null
  ativa: boolean
  classificacaoDFC?: 'CAIXA' | 'OPERACIONAL' | 'INVESTIMENTO' | 'FINANCIAMENTO'
}

export interface Plan { id: string; empresaId: string; modeloVersao: number; contas: Account[] }

export interface Entry {
  id: string
  empresaId: string
  exercicioId: string
  periodoId: string
  data: string
  numero: string | null
  origem: Origin
  status: EntryStatus
  historico: string
  estornoDeId: string | null
}
export interface LineInput { contaId: string; tipo: Side; valor: string }
export interface EntryLine extends LineInput { id: string; historico: string | null }
export interface EntryDetail { lancamento: Entry; partidas: EntryLine[] }
export interface OpeningResult { lancamentoId: string; numero: string; data: string }
