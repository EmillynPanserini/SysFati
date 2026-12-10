package br.com.sysfati.hospedagem;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Limites da versão completa hospedada em plano gratuito (perfil {@code cloud}). Generosos para o uso normal,
 * existem para proteger o armazenamento e a computação gratuitos contra abuso.
 */
@Validated
@ConfigurationProperties("sysfati.cloud")
public record ConfiguracaoNuvem(
        @Min(1) @Max(1000) int maxCadastrosPorHora,
        @Min(1) @Max(100000) int maxUsuarios,
        @Min(1) @Max(100) int maxEmpresasPorUsuario,
        @Min(10) @Max(100000) int maxLancamentosPorUsuario,
        @Min(20) @Max(500000) int maxPartidasPorUsuario,
        @Min(1) @Max(10000) int maxProdutosPorUsuario,
        @Min(150) @Max(20000) int maxContasContabeisPorUsuario,
        @Min(10) @Max(1200) int maxEscritasPorMinuto,
        @Min(1) @Max(990) int limiteBancoMb) {
}
