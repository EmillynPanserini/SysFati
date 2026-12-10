package br.com.sysfati.infrastructure.pdf;

import br.com.sysfati.application.contabil.dto.Balancete;
import br.com.sysfati.application.contabil.dto.BalancoPatrimonial;
import br.com.sysfati.domain.contabil.enums.ClassificacaoBP;
import br.com.sysfati.domain.contabil.enums.GrupoConta;
import br.com.sysfati.domain.contabil.enums.NaturezaConta;
import br.com.sysfati.domain.contabil.enums.TipoConta;
import org.junit.jupiter.api.Test;
import org.openpdf.text.pdf.PdfReader;
import org.openpdf.text.pdf.parser.PdfTextExtractor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RelatoriosPdfTest {

    /**
     * F5: o Balanço mostra o saldo do razão com a natureza D/C (como o Livro Razão) e o valor demonstrado no
     * grupo, sem alterar nenhum dos dois valores recebidos do serviço; a legenda explica a diferença.
     */
    @Test
    void balancoMostraSaldoDoRazaoComNaturezaEValorDoBalancoInalterado() throws Exception {
        var exercicio = new Balancete.Exercicio(UUID.randomUUID(), (short) 2027,
                LocalDate.of(2027, 1, 1), LocalDate.of(2027, 12, 31));
        var empresa = new Balancete.Empresa(UUID.randomUUID(), "Empresa de Teste Ltda.", null);
        var caixa = conta("1.1.01.001", "Caixa Geral", NaturezaConta.DEVEDORA, GrupoConta.ATIVO, false);
        var depreciacao = conta("1.2.03.002", "Depreciação Acumulada", NaturezaConta.CREDORA, GrupoConta.ATIVO, true);
        var fornecedor = conta("2.1.01.001", "Fornecedores", NaturezaConta.CREDORA, GrupoConta.PASSIVO, false);
        var capital = conta("3.1.001", "Capital Social Subscrito", NaturezaConta.CREDORA, GrupoConta.PATRIMONIO_LIQUIDO, false);
        var dados = new BalancoPatrimonial(empresa, exercicio, LocalDate.of(2027, 1, 31), List.of(
                new BalancoPatrimonial.Secao(ClassificacaoBP.ATIVO_CIRCULANTE, List.of(
                        new BalancoPatrimonial.Linha(caixa, dec("1020.00"), dec("1020.00"))), dec("1020.00")),
                new BalancoPatrimonial.Secao(ClassificacaoBP.ATIVO_NAO_CIRCULANTE, List.of(
                        new BalancoPatrimonial.Linha(depreciacao, dec("-50.00"), dec("-50.00"))), dec("-50.00")),
                new BalancoPatrimonial.Secao(ClassificacaoBP.PASSIVO_CIRCULANTE, List.of(
                        new BalancoPatrimonial.Linha(fornecedor, dec("10.00"), dec("-10.00"))), dec("-10.00")),
                new BalancoPatrimonial.Secao(ClassificacaoBP.PATRIMONIO_LIQUIDO, List.of(
                        new BalancoPatrimonial.Linha(capital, dec("-1000.00"), dec("1000.00"))), dec("1000.00"))),
                dec("970.00"), dec("-10.00"), dec("1000.00"), dec("-20.00"), dec("980.00"), dec("0.00"), true);

        String texto = texto(new RelatoriosPdf().balanco(dados));

        assertThat(texto).contains("Saldo no razão (R$)", "Valor no Balanço (R$)")
                .doesNotContain("Saldo contábil (R$)", "Valor apresentado (R$)");
        // Linha: conta, saldo do razão com natureza, valor no Balanço (o mesmo número recebido, com o mesmo sinal).
        // O extrator junta células sem separador: compara sem espaços.
        assertThat(texto.replace(" ", "")).contains(semEspacos("1.1.01.001 — Caixa Geral 1.020,00 D 1.020,00"))
                .contains(semEspacos("1.2.03.002 — Depreciação Acumulada (redutora) 50,00 C -50,00"))
                .contains(semEspacos("2.1.01.001 — Fornecedores 10,00 D -10,00"))
                .contains(semEspacos("3.1.001 — Capital Social Subscrito 1.000,00 C 1.000,00"))
                .doesNotContain("-1.000,00");
        assertThat(texto).contains("D = devedor, C = credor", "Valor negativo no Balanço indica conta redutora");
        assertThat(RelatoriosPdf.saldoNoRazao(BigDecimal.ZERO)).isEqualTo("0,00");
    }

    private static Balancete.Conta conta(String codigo, String nome, NaturezaConta natureza, GrupoConta grupo,
                                         boolean redutora) {
        return new Balancete.Conta(UUID.randomUUID(), null, codigo, nome, TipoConta.ANALITICA, natureza, true, grupo,
                null, null, redutora, null);
    }

    private static String semEspacos(String texto) {
        return texto.replace(" ", "");
    }

    private static BigDecimal dec(String valor) {
        return new BigDecimal(valor);
    }

    private static String texto(byte[] pdf) throws Exception {
        var conteudo = new StringBuilder();
        try (var leitor = new PdfReader(pdf)) {
            var extrator = new PdfTextExtractor(leitor);
            for (int i = 1; i <= leitor.getNumberOfPages(); i++) {
                conteudo.append(extrator.getTextFromPage(i)).append(' ');
            }
        }
        return conteudo.toString().replaceAll("\\s+", " ");
    }
}
