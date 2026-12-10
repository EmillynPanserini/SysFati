package br.com.sysfati.application.contabil.dto;

import java.time.LocalDate;
import java.util.List;

public record LivroRazaoIdentificado(LivroDiario.Empresa empresa, LivroDiario.Exercicio exercicio,
                                    LocalDate inicio, LocalDate fim, List<LivroRazao> contas,
                                    boolean integral) {}
