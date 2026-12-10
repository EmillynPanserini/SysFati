export interface Product {
  id: string
  codigo: string
  descricao: string
  unidade: string
  ativo: boolean
}

export interface StockMovement {
  id: string
  data: string
  tipo: 'ENTRADA' | 'SAIDA'
  quantidade: string
  valorTotal: string
  lancamentoId: string | null
  periodoId: string
  exercicioId: string
}

export interface Reversal {
  operacaoOriginalId: string
  lancamentoOriginalId: string | null
  lancamentoEstornoId: string | null
  numeroContabil: string | null
  data: string
}

export interface StockSheet {
  produto: Product
  saldo: { quantidade: string; valor: string }
  movimentos: StockMovement[]
  reversoes: Reversal[]
  lotes: { entradaId: string; data: string; quantidadeOriginal: string; custoUnitario: string; quantidadeRestante: string; valorRestante: string }[]
}

export interface StockResult {
  movimentoId: string
  lancamentoId: string
  numeroContabil: string
  quantidade: string
  valorComercial: string
  custoEstoque: string
}

export interface Reconciliation {
  dataBase: string
  itens: {
    modulo: string
    conta: { id: string; codigo: string; nome: string }
    saldoContabil: string
    saldoOperacional: string | null
    diferenca: string | null
    diagnostico: string
    saldoPendenteDeImportacao: string | null
    saldoManualLiquido: string | null
  }[]
}

export interface AnnualClosing {
  exercicioOrigemId: string
  exercicioDestinoId: string
  lancamentoEncerramentoId: string | null
  lancamentoAberturaId: string | null
  resultado: string
}

export interface AuditDetails {
  campos: Record<string, string>
  competencias: Record<string, string>[]
  partidas?: Record<string, string>[]
}

export interface AuditPage {
  pagina: number
  temProxima: boolean
  eventos: {
    id: string
    ocorridoEm: string
    acao: string
    entidade: string
    entidadeId: string
    usuarioId: string
    empresaId: string | null
    anteriores: AuditDetails | null
    novos: AuditDetails | null
  }[]
}
