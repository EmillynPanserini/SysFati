package br.com.sysfati.demo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Limites do ambiente de demonstração (perfil {@code demo}). Só existe com esse perfil: fora dele nenhuma
 * classe deste pacote é carregada.
 */
@Validated
@ConfigurationProperties("sysfati.demo")
public record ConfiguracaoDemonstracao(
        @Min(1) @Max(168) int validadeHoras,
        @Min(1) @Max(1000) int maxContasAtivas,
        @Min(1) @Max(1000) int maxContasPorHora,
        @Min(1) @Max(20) int maxContasPorEnderecoPorHora,
        @Min(1) @Max(10) int maxEmpresasPorConta,
        @Min(10) @Max(5000) int maxLancamentosPorConta,
        @Min(20) @Max(20000) int maxPartidasPorConta,
        @Min(1) @Max(500) int maxProdutosPorConta,
        @Min(150) @Max(3000) int maxContasContabeisPorConta,
        @Min(10) @Max(600) int maxEscritasPorMinuto,
        @Min(50) @Max(490) int limiteBancoMb,
        @Min(1) @Max(500) int maxExclusoesPorLimpeza,
        @NotBlank String desenvolvedora,
        @NotBlank String github) {

    /** Domínio reservado (RFC 2606): os e-mails das contas temporárias nunca existem fora do sistema. */
    public static final String DOMINIO_EMAIL = "@demonstracao.sysfati.invalid";
    public static final String PREFIXO_EMAIL = "demo-";
}
