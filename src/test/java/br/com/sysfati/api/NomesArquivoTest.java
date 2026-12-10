package br.com.sysfati.api;

import br.com.sysfati.application.contabil.dto.LivroDiario;
import br.com.sysfati.application.contabil.dto.LivroRazao;
import br.com.sysfati.application.contabil.dto.LivroRazaoIdentificado;
import br.com.sysfati.application.contabil.dto.Balancete;
import br.com.sysfati.application.contabil.dto.BalancoPatrimonial;
import br.com.sysfati.domain.contabil.enums.NaturezaConta;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class NomesArquivoTest {

    private static final LocalDate INICIO = LocalDate.of(2027, 1, 1);
    private static final LocalDate FIM = LocalDate.of(2027, 1, 31);
    private static final String PADRAO = "sysfati-[a-z0-9]+(-[a-z0-9]+)*\\.(pdf|xlsx)";

    /** F6: PDF e Excel do mesmo documento têm o mesmo nome-base, sem identificadores internos. */
    @Test
    void pdfEExcelUsamOMesmoPadraoSemIdentificadoresInternos() {
        String empresa = "Aceite Exportações Ltda.";
        assertThat(NomesArquivo.intervalo("diario", empresa, INICIO, FIM, "pdf"))
                .isEqualTo("sysfati-diario-aceite-exportacoes-ltda-2027-01-01-a-2027-01-31.pdf");
        assertThat(NomesArquivo.intervalo("diario", empresa, INICIO, FIM, "xlsx"))
                .isEqualTo("sysfati-diario-aceite-exportacoes-ltda-2027-01-01-a-2027-01-31.xlsx");
        assertThat(NomesArquivo.naData("bp", empresa, FIM, "pdf")).isEqualTo("sysfati-bp-aceite-exportacoes-ltda-2027-01-31.pdf");
        assertThat(NomesArquivo.intervalo("dre", empresa, FIM, FIM, "xlsx")).isEqualTo("sysfati-dre-aceite-exportacoes-ltda-2027-01-31.xlsx");
        assertThat(NomesArquivo.semRecorte("plano-contas", empresa, "xlsx")).isEqualTo("sysfati-plano-contas-aceite-exportacoes-ltda.xlsx");
        assertThat(NomesArquivo.intervalo("historico", empresa, null, null, "pdf")).isEqualTo("sysfati-historico-aceite-exportacoes-ltda.pdf");
    }

    @Test
    void limpaCaracteresELimitaONomeDaEmpresa() {
        String nome = NomesArquivo.naData("bp", "  Ação & Cia. / Comércio \"Ñandu\" <> Indústria e Serviços Gerais do Brasil S.A.  ", FIM, "pdf");
        assertThat(nome).matches(PADRAO).doesNotContain("--").startsWith("sysfati-bp-acao-cia-comercio-nandu-industria")
                .endsWith("-2027-01-31.pdf");
        assertThat(NomesArquivo.trecho("Comércio/../..\\x")).isEqualTo("comercio-x");
        assertThat(NomesArquivo.semRecorte("plano-contas", "!!!", "xlsx")).isEqualTo("sysfati-plano-contas.xlsx");
    }

    @Test
    void razaoUsaOCodigoDaContaENaoOIdentificador() {
        var empresa = new LivroDiario.Empresa(UUID.randomUUID(), "Empresa Teste", null);
        var exercicio = new LivroDiario.Exercicio(UUID.randomUUID(), (short) 2027, INICIO, LocalDate.of(2027, 12, 31));
        var contaId = UUID.randomUUID();
        var conta = new LivroRazao(UUID.randomUUID(), exercicio.id(), INICIO, FIM,
                new LivroRazao.Conta(contaId, "1.1.01.001", "Caixa Geral", NaturezaConta.DEVEDORA), List.of(), null);
        var umaConta = new LivroRazaoIdentificado(empresa, exercicio, INICIO, FIM, List.of(conta), false);
        String pdf = NomesArquivo.intervalo(RelatoriosPdfController.documentoRazao(umaConta), empresa.razaoSocial(), INICIO, FIM, "pdf");
        assertThat(pdf).isEqualTo("sysfati-razao-1-1-01-001-empresa-teste-2027-01-01-a-2027-01-31.pdf")
                .doesNotContain(contaId.toString());
        assertThat(RelatoriosExcelController.nome(umaConta)).isEqualTo(pdf.replace(".pdf", ".xlsx"));
        assertThat(RelatoriosPdfController.documentoRazao(
                new LivroRazaoIdentificado(empresa, exercicio, INICIO, FIM, List.of(conta), true))).isEqualTo("razao-integral");
    }

    @Test
    void excelDasDemonstracoesSegueOPadrao() {
        var empresa = new Balancete.Empresa(UUID.randomUUID(), "Empresa Teste", null);
        var exercicio = new Balancete.Exercicio(UUID.randomUUID(), (short) 2027, INICIO, LocalDate.of(2027, 12, 31));
        var bp = new BalancoPatrimonial(empresa, exercicio, FIM, List.of(), BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, true);
        assertThat(RelatoriosExcelController.nome(bp)).isEqualTo("sysfati-bp-empresa-teste-2027-01-31.xlsx");
    }
}
