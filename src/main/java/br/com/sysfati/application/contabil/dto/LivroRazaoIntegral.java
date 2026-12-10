package br.com.sysfati.application.contabil.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record LivroRazaoIntegral(UUID empresaId, UUID exercicioId, LocalDate inicio, LocalDate fim,
                                List<LivroRazao> contas) {
    public LivroRazaoIntegral {
        contas = List.copyOf(contas);
    }
}
