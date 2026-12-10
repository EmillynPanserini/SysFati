package br.com.sysfati.security;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("sysfati.autenticacao")
record ConfiguracaoLimitesAutenticacao(
        @Min(1) int cadastrosPorMinuto,
        @Min(1) int loginsPorMinuto,
        @Min(1) int falhasLoginPorMinuto,
        @Min(1) int alteracoesSenhaPorMinuto,
        @Min(1) int tokensCsrfPorMinuto,
        @Min(1) int postsPorMinuto,
        @Min(1) @Max(64) int operacoesSimultaneas,
        @Min(1024) @Max(65536) int corpoMaximoBytes) {
}
