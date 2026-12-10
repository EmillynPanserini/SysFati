package br.com.sysfati.application.contabil.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record HistoricoLancamentos(LivroDiario.Empresa empresa, LivroDiario.Exercicio exercicio,
                                   LocalDate inicio, LocalDate fim, List<Registro> registros) {

    public record Registro(LancamentoConsultado.Resumo lancamento, short mes,
                           OffsetDateTime confirmadoEm, UUID confirmadoPorId,
                           List<LivroDiario.Partida> partidas) {}
}
