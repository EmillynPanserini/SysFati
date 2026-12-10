package br.com.sysfati.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.time.LocalDate;
import java.util.UUID;

record ReversaoEntrada(@NotNull UUID periodoDestinoId, @NotNull LocalDate data, @NotBlank @Pattern(regexp = TEXTO_SEM_NUL) String historico)
        implements EntradaApi {}
