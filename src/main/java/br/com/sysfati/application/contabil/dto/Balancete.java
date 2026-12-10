package br.com.sysfati.application.contabil.dto;

import br.com.sysfati.domain.contabil.ApuracaoSaldos.Resumo;
import br.com.sysfati.domain.contabil.enums.ClassificacaoBP;
import br.com.sysfati.domain.contabil.enums.ClassificacaoDRE;
import br.com.sysfati.domain.contabil.enums.GrupoConta;
import br.com.sysfati.domain.contabil.enums.NaturezaConta;
import br.com.sysfati.domain.contabil.enums.TipoConta;
import br.com.sysfati.domain.contabil.repository.ContaContabilRepository.ContaDoPlano;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record Balancete(
        Empresa empresa, Exercicio exercicio, LocalDate inicio, LocalDate fim,
        List<Linha> linhas, Totais totais, Equilibrio equilibrio
) {
    public Balancete {
        linhas = List.copyOf(linhas);
    }

    public record Empresa(UUID id, String razaoSocial, String cnpj) {
    }

    public record Exercicio(UUID id, short ano, LocalDate dataInicio, LocalDate dataFim) {
    }

    public record Conta(
            UUID id, UUID contaPaiId, String codigo, String nome, TipoConta tipo, NaturezaConta natureza,
            boolean ativa, GrupoConta grupo, ClassificacaoBP classificacaoBP, ClassificacaoDRE classificacaoDRE,
            boolean contaRedutora, UUID contaReduzidaId
    ) {
        public static Conta daProjecao(ContaDoPlano conta) {
            return new Conta(conta.getId(), conta.getContaPaiId(), conta.getCodigo(), conta.getNome(),
                    conta.getTipo(), conta.getNatureza(), conta.getAtiva(), conta.getGrupo(), conta.getClassificacaoBP(),
                    conta.getClassificacaoDRE(), conta.getContaRedutora(), conta.getContaReduzidaId());
        }
    }

    public record Linha(Conta conta, Resumo saldos) {
    }

    public record Totais(
            BigDecimal saldoAnteriorDevedor, BigDecimal saldoAnteriorCredor,
            BigDecimal debitos, BigDecimal creditos, BigDecimal saldoFinalDevedor, BigDecimal saldoFinalCredor
    ) {
        public Equilibrio verificarEquilibrio() {
            return new Equilibrio(saldoAnteriorDevedor.compareTo(saldoAnteriorCredor) == 0,
                    debitos.compareTo(creditos) == 0, saldoFinalDevedor.compareTo(saldoFinalCredor) == 0);
        }
    }

    public record Equilibrio(boolean saldoAnterior, boolean movimentos, boolean saldoFinal) {
    }
}
