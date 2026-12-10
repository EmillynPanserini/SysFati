package br.com.sysfati.infrastructure.excel;

import br.com.sysfati.application.contabil.dto.*;
import br.com.sysfati.domain.contabil.ErroContabil.RegraViolada;
import java.util.*;

public final class RelatoriosExcel {
    private RelatoriosExcel() {}
    private static List<Object> linha(Object... itens) { return Arrays.stream(itens).map(v -> v == null ? "" : v).toList(); }
    private static List<List<Object>> inicio(String titulo, Object empresa, Object ano, Object de, Object ate) {
        return new ArrayList<>(List.of(linha("SysFati", titulo), linha("Empresa", empresa), linha("Exercício", ano), linha("Início / data-base", de, "Fim", ate), linha("Valores em reais. Valores além da precisão numérica do Excel são texto decimal exato, identificado em comentário.")));
    }
    public static String gerar(Record documento) {
        List<List<Object>> rows;
        String titulo;
        switch (documento) {
            case LivroDiario d -> {
                titulo = "Diário"; rows = inicio(titulo, d.empresa().razaoSocial(), d.exercicio().ano(), d.inicio(), d.fim());
                rows.add(linha("Número", "Data", "Histórico", "Situação", "Origem", "Original", "Conta", "Descrição", "Natureza", "Valor", "Histórico da partida"));
                for (var l : d.lancamentos()) for (var p : l.partidas()) rows.add(linha(l.referencia().numero(), l.data(), l.historico(), l.status(), l.origem(), l.original() == null ? "" : l.original().numero(), p.codigoConta(), p.nomeConta(), p.tipo(), p.valor(), p.historico()));
                rows.add(linha("Total débitos", d.totalDebitos(), "Total créditos", d.totalCreditos()));
            }
            case LivroRazaoIdentificado d -> {
                titulo = "Razão"; rows = inicio(titulo, d.empresa().razaoSocial(), d.exercicio().ano(), d.inicio(), d.fim());
                for (var c : d.contas()) {
                    rows.add(linha("Conta", c.conta().codigo(), c.conta().nome()));
                    rows.add(linha("Saldo anterior", c.saldos().saldoAnterior().valor().abs(), c.saldos().saldoAnterior().natureza()));
                    rows.add(linha("Data", "Número", "Histórico", "Situação", "Natureza", "Valor", "Saldo acumulado", "Natureza saldo"));
                    for (var m : c.movimentos()) rows.add(linha(m.data(), m.numeroLancamento(), m.historicoLancamento(), m.status(), m.tipo(), m.valor(), m.saldoAcumulado().valor().abs(), m.saldoAcumulado().natureza()));
                    rows.add(linha("Débitos", c.saldos().totalDebitos(), "Créditos", c.saldos().totalCreditos(), "Saldo final", c.saldos().saldoFinal().valor().abs(), c.saldos().saldoFinal().natureza()));
                }
            }
            case Balancete d -> {
                titulo = "Balancete"; rows = inicio(titulo, d.empresa().razaoSocial(), d.exercicio().ano(), d.inicio(), d.fim());
                rows.add(linha("Código", "Conta", "Tipo", "Saldo anterior", "Natureza anterior", "Débitos", "Créditos", "Saldo final", "Natureza final"));
                for (var l : d.linhas()) rows.add(linha(l.conta().codigo(), l.conta().nome(), l.conta().tipo(), l.saldos().saldoAnterior().valor().abs(), l.saldos().saldoAnterior().natureza(), l.saldos().totalDebitos(), l.saldos().totalCreditos(), l.saldos().saldoFinal().valor().abs(), l.saldos().saldoFinal().natureza()));
                rows.add(linha("Totais somente analíticas", "Anterior devedor", d.totais().saldoAnteriorDevedor(), "Anterior credor", d.totais().saldoAnteriorCredor()));
                rows.add(linha("Débitos", d.totais().debitos(), "Créditos", d.totais().creditos(), "Final devedor", d.totais().saldoFinalDevedor(), "Final credor", d.totais().saldoFinalCredor()));
            }
            case BalancoPatrimonial d -> {
                titulo = "Balanço Patrimonial"; rows = inicio(titulo, d.empresa().razaoSocial(), d.exercicio().ano(), d.dataBase(), "");
                rows.add(linha("Seção", "Código", "Conta", "Tipo", "Saldo no razão (devedor +, credor −)", "Valor no Balanço"));
                for (var s : d.secoes()) { for (var l : s.linhas()) rows.add(linha(s.classificacao(), l.conta().codigo(), l.conta().nome(), l.conta().tipo(), l.saldoContabil(), l.valorApresentado())); rows.add(linha("Total", s.classificacao(), s.total())); }
                rows.add(linha("Ativo", d.ativo(), "Passivo", d.passivo(), "Patrimônio líquido", d.patrimonioLiquido()));
                rows.add(linha("Resultado não encerrado", d.resultadoNaoEncerrado(), "Diferença patrimonial", d.diferencaPatrimonial(), "Equilibrado", d.equilibrado()));
            }
            case Dre d -> {
                titulo = "DRE"; rows = inicio(titulo, d.empresa().razaoSocial(), d.exercicio().ano(), d.inicio(), d.fim());
                rows.add(linha("Rubrica", "Valor demonstrado", "Movimentos econômicos", "Abertura importada", "Estornos de abertura", "Acumulado até fim"));
                for (var l : d.linhas()) rows.add(linha(l.rubrica(), l.valorDemonstrado(), l.valores().movimentosEconomicos(), l.valores().aberturaImportada(), l.valores().estornosDeAbertura(), l.valores().acumuladoAteFim()));
                rows.add(linha("Abertura com resultado", d.dataAberturaComResultado(), "Histórico anterior sem detalhamento", d.historicoAnteriorAMigracaoSemDetalhamento(), "Abertura incluída no intervalo", d.incluiAberturaNoResultadoDoIntervalo()));
            }
            case Dfc d -> {
                if (!d.reconciliado()) throw new RegraViolada("Classifique os fluxos pendentes antes de exportar a DFC.");
                titulo = "DFC * Método Direto"; rows = inicio(titulo, d.empresa().razaoSocial(), d.exercicio().ano(), d.inicio(), d.fim());
                rows.add(linha("Data", "Número", "Histórico", "Atividade", "Fluxo"));
                for (var f : d.fluxos()) rows.add(linha(f.data(), f.numero(), f.historico(), f.atividade(), f.valor()));
                rows.add(linha("Saldo anterior", d.saldoInicial(), "Abertura no recorte", d.ajustesAbertura()));
                rows.add(linha("Operacional", d.operacional(), "Investimento", d.investimento(), "Financiamento", d.financiamento()));
                rows.add(linha("Variação líquida", d.variacaoLiquida(), "Saldo final", d.saldoFinal(), "Reconciliado", d.reconciliado()));
            }
            default -> throw new RegraViolada("Relatório indisponível.");
        }
        return PlanilhaExcel.escrever(titulo.replace("*", "-"), rows); // nomes de aba do Excel não admitem asterisco
    }
}
