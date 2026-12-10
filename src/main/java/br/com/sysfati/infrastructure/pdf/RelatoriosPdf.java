package br.com.sysfati.infrastructure.pdf;

import br.com.sysfati.application.contabil.dto.Balancete;
import br.com.sysfati.application.contabil.dto.BalancoPatrimonial;
import br.com.sysfati.application.contabil.dto.Dre;
import br.com.sysfati.application.contabil.dto.HistoricoLancamentos;
import br.com.sysfati.application.contabil.dto.LivroDiario;
import br.com.sysfati.application.contabil.dto.LivroRazao;
import br.com.sysfati.application.contabil.dto.LivroRazaoIdentificado;
import br.com.sysfati.domain.contabil.ApuracaoSaldos.Saldo;
import br.com.sysfati.domain.contabil.enums.ClassificacaoBP;
import br.com.sysfati.domain.contabil.enums.StatusLancamento;
import br.com.sysfati.domain.contabil.enums.TipoConta;
import br.com.sysfati.domain.contabil.enums.TipoPartida;
import org.springframework.stereotype.Component;

import java.util.List;

import static br.com.sysfati.infrastructure.pdf.DocumentoPdf.data;
import static br.com.sysfati.infrastructure.pdf.DocumentoPdf.dinheiro;
import static br.com.sysfati.infrastructure.pdf.DocumentoPdf.instante;
import static br.com.sysfati.infrastructure.pdf.DocumentoPdf.intervalo;

@Component
public class RelatoriosPdf {

    public byte[] dfc(br.com.sysfati.application.contabil.dto.Dfc dados) {
        if (!dados.reconciliado()) throw new br.com.sysfati.domain.contabil.ErroContabil.RegraViolada("Classifique os fluxos pendentes antes de exportar a DFC.");
        return DocumentoPdf.gerar(cabecalho("DFC * Método Direto", dados.empresa(), dados.exercicio(), intervalo(dados.inicio(), dados.fim())), false, pdf -> {
            pdf.nota("Caixa e equivalentes conforme classificação do plano. Abertura é posição inicial, não fluxo.");
            var tabela = pdf.tabela(new float[]{1, 2, 2, 1}, null, "Data / nº", "Histórico", "Atividade", "Valor (R$)");
            for (var fluxo : dados.fluxos()) pdf.linha(tabela, false, 3, data(fluxo.data()) + " / " + fluxo.numero(), fluxo.historico(), fluxo.atividade().name(), dinheiro(fluxo.valor()));
            pdf.adicionar(tabela);
            var totais = pdf.tabela(new float[]{3, 1}, null, "Conciliação", "Valor (R$)");
            pdf.linha(totais, true, 1, "Saldo anterior", dinheiro(dados.saldoInicial()));
            pdf.linha(totais, true, 1, "Abertura no recorte", dinheiro(dados.ajustesAbertura()));
            pdf.linha(totais, true, 1, "Operacional", dinheiro(dados.operacional()));
            pdf.linha(totais, true, 1, "Investimento", dinheiro(dados.investimento()));
            pdf.linha(totais, true, 1, "Financiamento", dinheiro(dados.financiamento()));
            pdf.linha(totais, true, 1, "Variação líquida", dinheiro(dados.variacaoLiquida()));
            pdf.linha(totais, true, 1, "Saldo final", dinheiro(dados.saldoFinal()));
            pdf.adicionar(totais);
        });
    }

    public byte[] historico(HistoricoLancamentos dados) {
        return DocumentoPdf.gerar(cabecalho("Histórico integral de lançamentos", dados.empresa(), dados.exercicio(),
                intervalo(dados.inicio(), dados.fim())), false, pdf -> {
            pdf.nota("Recorte de um único exercício. Rascunhos pendentes não integram a escrituração e não compõem saldos.");
            pdf.nota("Lançamentos removidos não constam neste documento. Cancelamentos auditados podem ser consultados na auditoria.");
            if (dados.registros().isEmpty()) {
                pdf.texto("Nenhum lançamento no intervalo.");
            }
            for (var registro : dados.registros()) {
                var l = registro.lancamento();
                String contexto = referencia(l.id(), l.numero(), data(l.data())) + " • " + l.origem() + " • "
                        + (l.status() == StatusLancamento.RASCUNHO ? "RASCUNHO — não escriturado" : l.status());
                pdf.secao(contexto);
                pdf.nota("Competência " + "%02d".formatted(registro.mes()) + "/" + dados.exercicio().ano()
                        + " • " + l.periodoId());
                if (registro.confirmadoEm() != null) {
                    pdf.nota("Confirmação " + instante(registro.confirmadoEm())
                            + (registro.confirmadoPorId() == null ? "" : " • Responsável " + registro.confirmadoPorId()));
                }
                if (l.estornoDeId() != null) {
                    pdf.nota("Estorno de " + l.estornoDeId());
                }
                pdf.texto(l.historico());
                adicionarPartidas(pdf, contexto, registro.partidas(), null);
            }
        });
    }

    public byte[] diario(LivroDiario dados) {
        return DocumentoPdf.gerar(cabecalho("Livro Diário", dados.empresa(), dados.exercicio(),
                intervalo(dados.inicio(), dados.fim())), false, pdf -> {
            if (dados.lancamentos().isEmpty()) {
                pdf.texto("Nenhum lançamento escriturado no intervalo.");
            }
            for (var l : dados.lancamentos()) {
                var ref = l.referencia();
                String contexto = referencia(ref.id(), ref.numero(), data(l.data())) + " • " + l.origem() + " • " + l.status();
                pdf.secao(contexto);
                if (l.original() != null) {
                    var original = l.original();
                    pdf.nota("Estorno de nº " + original.numero() + " • " + original.id()
                            + " • Exercício " + original.exercicioId());
                }
                pdf.texto(l.historico());
                adicionarPartidas(pdf, contexto, l.partidas(),
                        new String[]{"Total do lançamento", "", dinheiro(l.totalDebitos()), dinheiro(l.totalCreditos())});
            }
            var tabela = pdf.tabela(new float[]{2, 1, 1}, null, "Totais do Diário", "Débito (R$)", "Crédito (R$)");
            pdf.linha(tabela, true, 1, "Escrituração no intervalo", dinheiro(dados.totalDebitos()), dinheiro(dados.totalCreditos()));
            pdf.adicionar(tabela);
        });
    }

    private static void adicionarPartidas(DocumentoPdf pdf, String contexto,
                                          List<LivroDiario.Partida> partidas, String[] total) {
        if (partidas.isEmpty()) {
            pdf.nota("Sem partidas.");
            return;
        }
        var tabela = pdf.tabela(new float[]{2.5f, 2.1f, 1.35f, 1.35f}, contexto,
                "Conta contábil", "Histórico da partida", "Débito (R$)", "Crédito (R$)");
        for (var p : partidas) {
            pdf.linha(tabela, false, 2, p.codigoConta() + " — " + p.nomeConta(), p.historico(),
                    lado(p.tipo(), TipoPartida.DEBITO, p.valor()), lado(p.tipo(), TipoPartida.CREDITO, p.valor()));
        }
        if (total != null) {
            pdf.linha(tabela, true, 2, total);
        }
        pdf.adicionar(tabela);
    }

    public byte[] razao(LivroRazaoIdentificado dados) {
        String titulo = dados.integral() ? "Livro Razão integral" : "Livro Razão por conta";
        return DocumentoPdf.gerar(cabecalho(titulo, dados.empresa(), dados.exercicio(),
                intervalo(dados.inicio(), dados.fim())), true, pdf -> {
            if (dados.contas().isEmpty()) {
                pdf.texto("Nenhuma conta com movimentação ou saldo anterior no intervalo.");
            }
            for (var livro : dados.contas()) {
                adicionarConta(pdf, livro);
            }
        });
    }

    private static void adicionarConta(DocumentoPdf pdf, LivroRazao livro) {
        var conta = livro.conta();
        var resumo = livro.saldos();
        var tabela = pdf.tabela(new float[]{1, 2.65f, 3, 1.65f, 1.65f, 1.9f},
                conta.codigo() + " — " + conta.nome() + " • Natureza " + conta.natureza(),
                "Data", "Lançamento", "Histórico", "Débito (R$)", "Crédito (R$)", "Saldo (R$)");
        pdf.linha(tabela, true, 3, "", "Saldo anterior", "", "", "", saldo(resumo.saldoAnterior()));
        if (livro.movimentos().isEmpty()) {
            pdf.linha(tabela, false, 3, "", "", "Sem movimentação no intervalo.", "", "", "");
        }
        for (var m : livro.movimentos()) {
            pdf.linha(tabela, false, 3, data(m.data()), "Nº " + m.numeroLancamento() + "\n" + m.lancamentoId()
                            + "\n" + m.origem() + " • " + m.status(),
                    m.historicoLancamento() + (m.historicoPartida() == null ? "" : "\n" + m.historicoPartida()),
                    lado(m.tipo(), TipoPartida.DEBITO, m.valor()), lado(m.tipo(), TipoPartida.CREDITO, m.valor()),
                    saldo(m.saldoAcumulado()));
        }
        pdf.linha(tabela, true, 3, "", "Totais e saldo final", "", dinheiro(resumo.totalDebitos()),
                dinheiro(resumo.totalCreditos()), saldo(resumo.saldoFinal()));
        pdf.adicionar(tabela);
    }

    public byte[] balancete(Balancete dados) {
        return DocumentoPdf.gerar(cabecalho("Balancete de verificação", dados.empresa(), dados.exercicio(),
                intervalo(dados.inicio(), dados.fim())), true, pdf -> {
            if (dados.linhas().isEmpty()) {
                pdf.texto("Nenhuma conta no recorte.");
            }
            var tabela = pdf.tabela(new float[]{3, 1.5f, 1.45f, 1.45f, 1.5f}, null,
                    "Conta contábil", "Saldo anterior (R$)", "Débito (R$)", "Crédito (R$)", "Saldo final (R$)");
            for (var l : dados.linhas()) {
                var conta = l.conta();
                var resumo = l.saldos();
                boolean sintetica = conta.tipo() == TipoConta.SINTETICA;
                pdf.linha(tabela, sintetica, 1, (sintetica ? "" : "    ") + conta.codigo() + " — " + conta.nome(),
                        saldo(resumo.saldoAnterior()), dinheiro(resumo.totalDebitos()),
                        dinheiro(resumo.totalCreditos()), saldo(resumo.saldoFinal()));
            }
            var t = dados.totais();
            pdf.linha(tabela, true, 1, "Totais oficiais",
                    dinheiro(t.saldoAnteriorDevedor()) + " D\n" + dinheiro(t.saldoAnteriorCredor()) + " C",
                    dinheiro(t.debitos()), dinheiro(t.creditos()),
                    dinheiro(t.saldoFinalDevedor()) + " D\n" + dinheiro(t.saldoFinalCredor()) + " C");
            pdf.adicionar(tabela);
            var e = dados.equilibrio();
            pdf.nota("Equilíbrio • Saldo anterior: " + equilibrio(e.saldoAnterior()) + " • Movimentos: "
                    + equilibrio(e.movimentos()) + " • Saldo final: " + equilibrio(e.saldoFinal()));
        });
    }

    public byte[] balanco(BalancoPatrimonial dados) {
        return DocumentoPdf.gerar(cabecalho("Balanço Patrimonial", dados.empresa(), dados.exercicio(),
                "Data-base " + data(dados.dataBase())), false, pdf -> {
            for (var secao : dados.secoes()) {
                var tabela = pdf.tabela(new float[]{3.5f, 1.6f, 1.6f}, secaoBp(secao.classificacao()),
                        "Conta contábil", "Saldo no razão (R$)", "Valor no Balanço (R$)");
                for (var l : secao.linhas()) {
                    var conta = l.conta();
                    pdf.linha(tabela, conta.tipo() == TipoConta.SINTETICA, 1, conta.codigo() + " — " + conta.nome()
                                    + (conta.contaRedutora() ? " (redutora)" : ""),
                            saldoNoRazao(l.saldoContabil()), dinheiro(l.valorApresentado()));
                }
                pdf.linha(tabela, true, 1, "Total da seção", "", dinheiro(secao.total()));
                pdf.adicionar(tabela);
            }
            var tabela = pdf.tabela(new float[]{3.2f, 1.5f}, null, "Totais patrimoniais", "Valor (R$)");
            pdf.linha(tabela, true, 1, "Ativo", dinheiro(dados.ativo()));
            pdf.linha(tabela, true, 1, "Passivo", dinheiro(dados.passivo()));
            pdf.linha(tabela, false, 1, "Patrimônio Líquido escriturado", dinheiro(dados.patrimonioLiquidoEscriturado()));
            pdf.linha(tabela, false, 1, "Resultado ainda não transferido", dinheiro(dados.resultadoNaoEncerrado()));
            pdf.linha(tabela, true, 1, "Patrimônio Líquido", dinheiro(dados.patrimonioLiquido()));
            pdf.linha(tabela, true, 1, "Diferença patrimonial", dinheiro(dados.diferencaPatrimonial()));
            pdf.adicionar(tabela);
            pdf.nota("Equilíbrio patrimonial: " + equilibrio(dados.equilibrado()));
            pdf.nota("Saldo no razão: saldo da conta com a sua natureza, como no Livro Razão (D = devedor, C = credor). "
                    + "Valor no Balanço: valor demonstrado no grupo (Ativo pelo saldo devedor; Passivo e Patrimônio "
                    + "Líquido pelo saldo credor). Valor negativo no Balanço indica conta redutora ou saldo contrário "
                    + "ao grupo.");
        });
    }

    public byte[] dre(Dre dados) {
        return DocumentoPdf.gerar(cabecalho("Demonstração do Resultado do Exercício", dados.empresa(), dados.exercicio(),
                intervalo(dados.inicio(), dados.fim())), false, pdf -> {
            if (dados.historicoAnteriorAMigracaoSemDetalhamento()) {
                pdf.nota("O histórico anterior à migração não contém detalhamento por movimento.");
            }
            if (dados.dataAberturaComResultado() != null) {
                pdf.nota("Abertura com resultado em " + data(dados.dataAberturaComResultado())
                        + (dados.incluiAberturaNoResultadoDoIntervalo()
                        ? ", incluída no resultado do intervalo." : ", fora do resultado do intervalo."));
            }
            var tabela = pdf.tabela(new float[]{3.2f, 1.5f}, null, "Rubrica", "Valor (R$)");
            for (var l : dados.linhas()) {
                boolean subtotal = switch (l.rubrica()) {
                    case RECEITA_LIQUIDA, RESULTADO_BRUTO, RESULTADO_OPERACIONAL,
                         RESULTADO_ANTES_DOS_TRIBUTOS, RESULTADO_LIQUIDO -> true;
                    default -> false;
                };
                String nome = rubrica(l.rubrica());
                if (l.rubrica() == Dre.Rubrica.RESULTADO_LIQUIDO) {
                    nome = nome.toUpperCase(java.util.Locale.forLanguageTag("pt-BR"));
                }
                pdf.linha(tabela, subtotal, 1, nome, dinheiro(l.valorDemonstrado()));
            }
            pdf.adicionar(tabela);
        });
    }

    private static String secaoBp(ClassificacaoBP secao) {
        return switch (secao) {
            case ATIVO_CIRCULANTE -> "Ativo circulante";
            case ATIVO_NAO_CIRCULANTE -> "Ativo não circulante";
            case PASSIVO_CIRCULANTE -> "Passivo circulante";
            case PASSIVO_NAO_CIRCULANTE -> "Passivo não circulante";
            case PATRIMONIO_LIQUIDO -> "Patrimônio Líquido";
        };
    }

    private static String rubrica(Dre.Rubrica rubrica) {
        return switch (rubrica) {
            case RECEITA_BRUTA -> "Receita bruta";
            case DEDUCOES_RECEITA -> "Deduções da receita";
            case RECEITA_LIQUIDA -> "Receita líquida";
            case CUSTOS -> "Custos";
            case RESULTADO_BRUTO -> "Resultado bruto";
            case DESPESAS_OPERACIONAIS -> "Despesas operacionais";
            case RESULTADO_OPERACIONAL -> "Resultado operacional";
            case RESULTADO_FINANCEIRO -> "Resultado financeiro";
            case OUTRAS_RECEITAS -> "Outras receitas";
            case OUTRAS_DESPESAS -> "Outras despesas";
            case RESULTADO_ANTES_DOS_TRIBUTOS -> "Resultado antes dos tributos";
            case TRIBUTOS_SOBRE_RESULTADO -> "Tributos sobre o resultado";
            case RESULTADO_LIQUIDO -> "Resultado líquido";
        };
    }

    private static DocumentoPdf.Cabecalho cabecalho(String titulo, LivroDiario.Empresa empresa,
                                                     LivroDiario.Exercicio exercicio, String recorte) {
        return new DocumentoPdf.Cabecalho(titulo, empresa.razaoSocial(), empresa.cnpj(), exercicio.ano(), recorte);
    }

    private static DocumentoPdf.Cabecalho cabecalho(String titulo, Balancete.Empresa empresa,
                                                     Balancete.Exercicio exercicio, String recorte) {
        return new DocumentoPdf.Cabecalho(titulo, empresa.razaoSocial(), empresa.cnpj(), exercicio.ano(), recorte);
    }

    private static String referencia(java.util.UUID id, Long numero, String data) {
        return data + " • " + (numero == null ? "Sem número contábil" : "Nº " + numero) + " • " + id;
    }

    private static String lado(TipoPartida tipo, TipoPartida coluna, java.math.BigDecimal valor) {
        return tipo == coluna ? dinheiro(valor) : "—";
    }

    private static String saldo(Saldo saldo) {
        return dinheiro(saldo.valor().abs()) + switch (saldo.natureza()) {
            case DEVEDOR -> " D";
            case CREDOR -> " C";
            case ZERADO -> "";
        };
    }

    /** Mesmo valor do saldo contábil (devedor positivo, credor negativo), escrito com a natureza D/C do Razão. */
    static String saldoNoRazao(java.math.BigDecimal saldo) {
        return dinheiro(saldo.abs()) + switch (saldo.signum()) {
            case 1 -> " D";
            case -1 -> " C";
            default -> "";
        };
    }

    private static String equilibrio(boolean equilibrado) {
        return equilibrado ? "equilibrado" : "divergente";
    }
}
