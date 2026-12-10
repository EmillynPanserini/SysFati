package br.com.sysfati.application.contabil.dto;

import br.com.sysfati.domain.contabil.enums.ClassificacaoDFC;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

public record Dfc(LivroDiario.Empresa empresa, LivroDiario.Exercicio exercicio, LocalDate inicio, LocalDate fim,
                  BigDecimal saldoInicial, BigDecimal ajustesAbertura, BigDecimal saldoFinal,
                  List<Fluxo> fluxos, List<Pendente> pendentes, BigDecimal operacional, BigDecimal investimento,
                  BigDecimal financiamento, BigDecimal variacaoLiquida, boolean reconciliado) {
    public record Fluxo(UUID lancamentoId, long numero, LocalDate data, String historico, ClassificacaoDFC atividade, BigDecimal valor) {}
    public record Pendente(UUID lancamentoId, long numero, String historico, BigDecimal variacao) {}
}
