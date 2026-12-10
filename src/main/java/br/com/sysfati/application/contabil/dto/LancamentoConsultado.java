package br.com.sysfati.application.contabil.dto;

import br.com.sysfati.domain.contabil.entity.LancamentoContabil;
import br.com.sysfati.domain.contabil.entity.PartidaContabil;
import br.com.sysfati.domain.contabil.enums.OrigemLancamento;
import br.com.sysfati.domain.contabil.enums.StatusLancamento;
import br.com.sysfati.domain.contabil.enums.TipoPartida;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class LancamentoConsultado {

    private LancamentoConsultado() {}

    public record Resumo(UUID id, UUID empresaId, UUID exercicioId, UUID periodoId, LocalDate data,
                         Long numero, OrigemLancamento origem, StatusLancamento status, String historico,
                         UUID estornoDeId) {
        public static Resumo de(LancamentoContabil lancamento) {
            return new Resumo(lancamento.getId(), lancamento.getEmpresaId(), lancamento.getExercicioId(),
                    lancamento.getPeriodoId(), lancamento.getData(), lancamento.getNumero(), lancamento.getOrigem(),
                    lancamento.getStatus(), lancamento.getHistorico(), lancamento.getEstornoDeId());
        }
    }

    public record Partida(UUID id, UUID contaId, TipoPartida tipo, BigDecimal valor, String historico) {
        public static Partida de(PartidaContabil partida) {
            return new Partida(partida.getId(), partida.getContaContabilId(), partida.getTipo(),
                    partida.getValor(), partida.getHistorico());
        }
    }

    public record Detalhe(Resumo lancamento, List<Partida> partidas) {}
}
