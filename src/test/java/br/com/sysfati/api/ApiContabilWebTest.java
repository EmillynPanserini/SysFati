package br.com.sysfati.api;

import org.junit.jupiter.api.Test;
import org.openpdf.text.pdf.PdfReader;
import org.openpdf.text.pdf.parser.PdfTextExtractor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.JsonNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
class ApiContabilWebTest {

    private static final String BASE = "/api/v1";
    private static final String EMPRESAS = BASE + "/empresas";
    private static final String SENHA = "frase de acesso para integração";
    private static final String DATA = "2026-11-01";

    @Autowired private MockMvc mvc;
    @Autowired private JsonMapper json;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void homFechamentoAntecipaDivergenciaDeEstoqueSemFecharCompetencias() throws Exception {
        Sessao titular = entrar();
        Cenario c = empresa(titular);
        String lancamento = criarRascunho(titular, c);
        enviar(post(lancamento + "/partidas"), titular, partida(c.conta("1.1.03.001"), "DEBITO")).andExpect(status().isCreated());
        enviar(post(lancamento + "/partidas"), titular, partida(c.conta("1.1.01.001"), "CREDITO")).andExpect(status().isCreated());
        enviar(post(lancamento + "/confirmacao"), titular, null).andExpect(status().isOk());
        var conferencia = corpo(enviar(get(c.exercicio() + "/fechamento"), titular, null).andExpect(status().isOk()));
        assertThat(conferencia.path("pendencias").toString()).contains("Conciliação operacional com divergências");
        enviar(post(c.exercicio() + "/fechamento"), titular, null).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("select count(*) from periodo_contabil where exercicio_id=? and status='ABERTO'",
                Integer.class, UUID.fromString(c.exercicioId()))).isEqualTo(2);
    }

    @Test
    void homFechamentoGuiadoConfereTransfereSemDuplicarEReverteFalha() throws Exception {
        Sessao titular = entrar();
        Cenario c = empresa(titular);
        String rascunho = criarRascunho(titular, c);
        enviar(get(c.exercicio() + "/fechamento"), titular, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.pendencias[0]").exists());
        enviar(post(c.exercicio() + "/fechamento"), titular, null).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("select count(*) from periodo_contabil where exercicio_id=? and status='ABERTO'", Integer.class, UUID.fromString(c.exercicioId()))).isEqualTo(2);
        incluirPartidasBalanceadas(titular, c, rascunho);
        enviar(post(rascunho + "/confirmacao"), titular, null).andExpect(status().isOk());
        enviar(get(c.exercicio() + "/fechamento"), titular, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.pendencias").isEmpty());
        var fechado = corpo(enviar(post(c.exercicio() + "/fechamento"), titular, null).andExpect(status().isOk()));
        var repetido = corpo(enviar(post(c.exercicio() + "/fechamento"), titular, null).andExpect(status().isOk()));
        assertThat(repetido).isEqualTo(fechado);
        assertThat(jdbc.queryForObject("select count(*) from exercicio_contabil where empresa_id=?", Integer.class, UUID.fromString(c.id()))).isEqualTo(2);
        assertThat(jdbc.queryForObject("select status from exercicio_contabil where id=?", String.class, UUID.fromString(c.exercicioId()))).isEqualTo("ENCERRADO");
    }

    @Test
    void homContinuidadeNaoFechaAnteriorComRascunho() throws Exception {
        Sessao titular = entrar();
        Cenario c = empresa(titular);
        criarRascunho(titular, c);
        var novo = corpo(enviar(post(c.empresa() + "/exercicios"), titular, Map.of("ano", 2027)).andExpect(status().isCreated()));
        assertThat(novo.path("exercicioOrigemId").isNull()).isTrue();
        assertThat(jdbc.queryForObject("select status from exercicio_contabil where id=?", String.class, UUID.fromString(c.exercicioId()))).isEqualTo("ABERTO");
    }

    @Test
    void homReenvioConcorrenteConfirmaUmaUnicaOperacao() throws Exception {
        Sessao titular = entrar();
        Cenario c = empresa(titular, "2027-01");
        String path = c.empresa() + "/operacoes-lancamento/" + UUID.randomUUID();
        var dados = Map.of("data", "2027-01-01", "historico", "s", "partidas", List.of(
                Map.of("contaId", c.conta("1.1.01.001"), "tipo", "DEBITO", "valor", "1.00"),
                Map.of("contaId", c.conta("1.1.02.001"), "tipo", "CREDITO", "valor", "1.00")));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var inicio = new CountDownLatch(1);
            java.util.concurrent.Callable<String> confirmar = () -> {
                inicio.await(5, TimeUnit.SECONDS);
                return corpo(enviar(post(path), titular, dados).andExpect(status().isOk())).path("id").asString();
            };
            var a = pool.submit(confirmar); var b = pool.submit(confirmar); inicio.countDown();
            assertThat(a.get(15, TimeUnit.SECONDS)).isEqualTo(b.get(15, TimeUnit.SECONDS));
        }
        assertThat(jdbc.queryForObject("select count(*) from lancamento_contabil where empresa_id=?", Integer.class, UUID.fromString(c.id()))).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from partida_contabil where lancamento_id in (select id from lancamento_contabil where empresa_id=?)", Integer.class, UUID.fromString(c.id()))).isEqualTo(2);
    }

    @Test
    void homExercicioAnteriorVazioTemContinuidadeSemLancamentoArtificial() throws Exception {
        Sessao titular = entrar();
        Cenario c = empresa(titular);
        var novo = corpo(enviar(post(c.empresa() + "/exercicios"), titular, Map.of("ano", 2027)).andExpect(status().isCreated()));
        assertThat(novo.path("exercicioOrigemId").asString()).isEqualTo(c.exercicioId());
        assertThat(jdbc.queryForObject("select status from exercicio_contabil where id=?", String.class, UUID.fromString(c.exercicioId()))).isEqualTo("ENCERRADO");
        assertThat(jdbc.queryForObject("select count(*) from lancamento_contabil where empresa_id=?", Integer.class, UUID.fromString(c.id()))).isZero();
        assertThat(jdbc.queryForObject("select count(*) from auditoria_evento where empresa_id=? and acao='CONTINUIDADE_AUTOMATICA_VAZIA'", Integer.class, UUID.fromString(c.id()))).isEqualTo(1);
        var repetido = corpo(enviar(post(c.empresa() + "/exercicios"), titular, Map.of("ano", 2027)).andExpect(status().isCreated()));
        assertThat(repetido.path("id").asString()).isEqualTo(novo.path("id").asString());
    }

    @Test
    void homConfirmacaoCompletaResolveDataEReenvioSemPersistenciaParcial() throws Exception {
        Sessao titular = entrar();
        Cenario c = empresa(titular, "2027-01");
        String path = c.empresa() + "/operacoes-lancamento/" + UUID.randomUUID();
        var dados = Map.of("data", "2027-03-15", "historico", "s", "partidas", List.of(
                Map.of("contaId", c.conta("1.1.01.001"), "tipo", "DEBITO", "valor", "1.00"),
                Map.of("contaId", c.conta("1.1.02.001"), "tipo", "CREDITO", "valor", "1.00")));
        var primeiro = corpo(enviar(post(path), titular, dados).andExpect(status().isOk()));
        var repetido = corpo(enviar(post(path), titular, dados).andExpect(status().isOk()));
        assertThat(repetido.path("id").asString()).isEqualTo(primeiro.path("id").asString());
        assertThat(primeiro.path("numero").asLong()).isEqualTo(1);
        enviar(get(path), titular, null).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(primeiro.path("id").asString()));
        enviar(get(path), entrar(), null).andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("select count(*) from exercicio_contabil where empresa_id=?", Integer.class, UUID.fromString(c.id()))).isEqualTo(1);
        assertThat(jdbc.queryForObject("select p.mes from lancamento_contabil l join periodo_contabil p on p.id=l.periodo_id where l.id=?", Integer.class, UUID.fromString(primeiro.path("id").asString()))).isEqualTo(3);
        var invalido = Map.of("data", "2027-03-15", "historico", "Falha atômica", "partidas", List.of(
                Map.of("contaId", c.conta("1.1.01.001"), "tipo", "DEBITO", "valor", "2.00"),
                Map.of("contaId", c.conta("1.1.02.001"), "tipo", "CREDITO", "valor", "1.00")));
        enviar(post(c.empresa() + "/operacoes-lancamento/" + UUID.randomUUID()), titular, invalido).andExpect(status().isUnprocessableContent());
        enviar(post(path), titular, invalido).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("select count(*) from lancamento_contabil where empresa_id=?", Integer.class, UUID.fromString(c.id()))).isEqualTo(1);
    }

    @Test
    void exportaSeisRelatoriosExcelComEmpresaFiltroEPrecisaoEDfcPdf() throws Exception {
        Sessao titular = entrar();
        Cenario c = empresa(titular);
        String lancamento = criarRascunho(titular, c);
        enviar(post(lancamento + "/partidas"), titular, partida(c.conta("1.1.01.001"), "DEBITO")).andExpect(status().isCreated());
        enviar(post(lancamento + "/partidas"), titular, partida(c.conta("4.1.001"), "CREDITO")).andExpect(status().isCreated());
        enviar(post(lancamento + "/confirmacao"), titular, null).andExpect(status().isOk());
        for (String tipo : List.of("diario", "razao", "balancete", "bp", "dre", "dfc")) {
            String url = c.exercicio() + "/relatorios/" + tipo + "/excel";
            mvc.perform(get(url)).andExpect(status().isUnauthorized());
            var response = corpo(enviar(get(url).param("inicio", DATA).param("fim", DATA).param("dataBase", DATA)
                    .param("contaId", c.conta("1.1.01.001")), titular, null).andExpect(status().isOk()));
            // F6: nome padronizado com documento, empresa e recorte; sem identificadores internos.
            assertThat(response.path("nome").asText()).startsWith("sysfati-" + tipo + "-")
                    .matches("sysfati-[a-z0-9]+(-[a-z0-9]+)*\\.xlsx").doesNotContainPattern("[0-9a-f]{8}-[0-9a-f]{4}-")
                    .contains("empresa-de-teste");
            byte[] bytes = java.util.Base64.getDecoder().decode(response.path("arquivo").asText());
            try (var workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(bytes))) {
                List<String> cells = new ArrayList<>();
                List<java.math.BigDecimal> numbers = new ArrayList<>();
                workbook.getSheetAt(0).forEach(row -> row.forEach(cell -> {
                    if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.NUMERIC) {
                        if (org.apache.poi.ss.usermodel.DateUtil.isCellDateFormatted(cell))
                            cells.add(cell.getLocalDateTimeCellValue().toLocalDate().toString());
                        else {
                            var number = java.math.BigDecimal.valueOf(cell.getNumericCellValue());
                            numbers.add(number); cells.add(number.toPlainString());
                        }
                    } else cells.add(cell.getStringCellValue());
                    assertThat(cell.getCellType()).isNotEqualTo(org.apache.poi.ss.usermodel.CellType.FORMULA);
                }));
                assertThat(numbers).anyMatch(number -> number.compareTo(new java.math.BigDecimal("10.25")) == 0);
                assertThat(cells).contains("SysFati", "Empresa de teste", DATA, "10.25");
                assertThat(cells).doesNotContain("RASCUNHO");
            }
        }
        assertThat(lerPdf(titular, c, "dfc", Map.of("inicio", DATA, "fim", DATA), "sysfati-dfc").texto())
                .contains("SysFati", "Método Direto", "10,25", "Operacional");
    }

    @Test
    void cadastraExportaImportaPlanoComIsolamentoECsrf() throws Exception {
        Sessao titular = entrar();
        Cenario c = empresa(titular);
        String path = c.empresa() + "/plano-contas";
        mvc.perform(post(path + "/contas").session(titular.http())).andExpect(status().isForbidden());
        enviar(post(path + "/contas"), titular, Map.of("codigo", "1.1.01.999", "descricao", "Caixa filial",
                "referencia", "1.1.01.001", "ativa", true)).andExpect(status().isNoContent());
        var planilha = corpo(enviar(get(path + "/excel"), titular, null).andExpect(status().isOk()));
        assertThat(planilha.path("nome").asText()).startsWith("sysfati-plano-contas-").endsWith(".xlsx")
                .doesNotContainPattern("[0-9a-f]{8}-[0-9a-f]{4}-");
        enviar(post(path + "/importacao"), titular, Map.of("arquivo", planilha.path("arquivo").asText()))
                .andExpect(status().isNoContent());
        enviar(get(path + "/excel"), entrar(), null).andExpect(status().isNotFound());
        enviar(post(path + "/importacao"), titular, Map.of("arquivo", "arquivo inválido"))
                .andExpect(status().isUnprocessableContent());
        assertThat(jdbc.queryForObject("select count(*) from conta_contabil c join plano_contas p on p.id=c.plano_contas_id where p.empresa_id=? and c.codigo='1.1.01.999'", Integer.class, UUID.fromString(c.id()))).isEqualTo(1);
    }

    @Test
    void protegeSessaoCsrfTitularidadeEPermiteHistoricoArquivado() throws Exception {
        mvc.perform(get(EMPRESAS)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTENTICACAO_NECESSARIA"));
        Sessao titular = entrar();
        Sessao outro = entrar();
        mvc.perform(post(EMPRESAS).session(titular.http())).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACESSO_PROIBIDO"));
        enviar(post(EMPRESAS), titular, Map.of("razaoSocial", "Empresa de teste",
                "inicioEscrituracao", "2026-11", "usuarioId", outro.usuarioId()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("REQUISICAO_INVALIDA"));

        Cenario c = empresa(titular);
        enviar(get(EMPRESAS), titular, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.itens[0].id").value(c.id()))
                .andExpect(jsonPath("$.itens[0].usuario").doesNotExist());
        enviar(get(EMPRESAS), outro, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.itens").isEmpty());
        var indisponivel = enviar(get(c.empresa()), outro, null).andExpect(status().isNotFound());
        var inexistente = enviar(get(EMPRESAS + "/" + UUID.randomUUID()), outro, null).andExpect(status().isNotFound());
        assertThat(corpo(indisponivel).path("detail")).isEqualTo(corpo(inexistente).path("detail"));
        enviar(get(c.exercicio() + "/relatorios/diario").param("inicio", DATA).param("fim", DATA), outro, null)
                .andExpect(status().isNotFound());

        enviar(patch(c.empresa()), titular, Map.of("nomeFantasia", "SysFati MVC"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.razaoSocial").value("Empresa de teste"))
                .andExpect(jsonPath("$.nomeFantasia").value("SysFati MVC"));
        enviar(post(c.empresa() + "/arquivamento"), titular, Map.of("motivo", "Término de atividade"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ativa").value(false));
        enviar(get(c.empresa() + "/plano-contas"), titular, null).andExpect(status().isOk());
        enviar(get(c.exercicio() + "/periodos"), titular, null).andExpect(status().isOk());
        enviar(get(c.exercicio() + "/relatorios/diario").param("inicio", DATA).param("fim", DATA), titular, null)
                .andExpect(status().isOk());
        enviar(post(c.empresa() + "/lancamentos"), titular, rascunho(c)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLITO_ESTADO"));
        enviar(get(c.empresa() + "/auditoria").param("acao", "ARQUIVAR_EMPRESA"), titular, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.eventos[0].acao").value("ARQUIVAR_EMPRESA"))
                .andExpect(jsonPath("$.tamanho").value(50));
        enviar(get(BASE + "/auditoria/pessoal").param("empresaId", c.id()), outro, null)
                .andExpect(status().isNotFound());
        enviar(get(BASE + "/auditoria/pessoal").param("empresaId", c.id()), titular, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.eventos").isNotEmpty());
        enviar(post(c.empresa() + "/reativacao"), titular, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.ativa").value(true));

        enviar(post(BASE + "/auth/logout"), titular, null).andExpect(status().isNoContent());
        mvc.perform(get(BASE + "/auth/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void escrituraAberturaPartidasEstornoELivrosComDecimaisEmTexto() throws Exception {
        Sessao titular = entrar();
        Cenario c = empresa(titular);
        String caixa = c.conta("1.1.01.001");
        String capital = c.conta("3.1.001");
        var abertura = Map.of("periodoId", c.periodoId(), "data", DATA, "historico", "Abertura",
                "saldos", List.of(partida(caixa, "DEBITO"), partida(capital, "CREDITO")));
        enviar(post(c.exercicio() + "/saldos-iniciais"), titular, abertura).andExpect(status().isCreated())
                .andExpect(jsonPath("$.origem").value("ABERTURA"));

        String lancamentos = c.empresa() + "/lancamentos";
        var criado = enviar(post(lancamentos), titular, rascunho(c)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.numero").isEmpty()).andExpect(jsonPath("$.status").value("RASCUNHO"));
        String id = corpo(criado).path("id").asString();
        String lancamento = lancamentos + "/" + id;
        criado.andExpect(header().string("Location", lancamento));
        enviar(get(lancamentos).param("exercicioId", c.exercicioId()).param("status", "RASCUNHO")
                        .param("tamanho", "1"), titular, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.itens[0].id").value(id))
                .andExpect(jsonPath("$.temProxima").value(false));
        enviar(post(lancamento + "/confirmacao"), titular, null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("REGRA_CONTABIL"));
        var debito = enviar(post(lancamento + "/partidas"), titular, partida(caixa, "DEBITO"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.valor").value("10.25"));
        String partidaId = corpo(debito).path("id").asString();
        enviar(delete(lancamento + "/partidas/" + partidaId), titular, null).andExpect(status().isNoContent());
        enviar(post(lancamento + "/partidas"), titular, partida(caixa, "DEBITO")).andExpect(status().isCreated());
        enviar(post(lancamento + "/partidas"), titular, partida(c.conta("4.1.001"), "CREDITO"))
                .andExpect(status().isCreated());
        enviar(get(lancamento), titular, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.lancamento.id").value(id)).andExpect(jsonPath("$.partidas.length()").value(2))
                .andExpect(jsonPath("$.lancamento.usuario").doesNotExist());
        enviar(post(lancamento + "/confirmacao"), titular, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.numero").value(2));
        enviar(post(lancamento + "/partidas"), titular, partida(caixa, "DEBITO")).andExpect(status().isConflict());

        var dadosEstorno = Map.of("exercicioDestinoId", c.exercicioId(), "periodoDestinoId", c.periodoId(),
                "data", "2026-11-02", "historico", "Estorno do lançamento");
        String estorno = corpo(enviar(post(lancamento + "/estornos"), titular, dadosEstorno)
                .andExpect(status().isCreated()).andExpect(jsonPath("$.estornoDeId").value(id))).path("id").asString();
        enviar(post(lancamento + "/estornos"), titular, dadosEstorno).andExpect(status().isConflict());
        enviar(delete(c.empresa() + "/estornos/" + estorno), titular, null).andExpect(status().isNoContent());
        String novoEstorno = corpo(enviar(post(lancamento + "/estornos"), titular, dadosEstorno)
                .andExpect(status().isCreated())).path("id").asString();
        enviar(post(c.empresa() + "/estornos/" + novoEstorno + "/confirmacao"), titular, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.origem").value("ESTORNO"));

        String relatorios = c.exercicio() + "/relatorios";
        for (String relatorio : List.of("diario", "razao", "balancete", "dre")) {
            enviar(get(relatorios + "/" + relatorio).param("inicio", DATA).param("fim", "2026-11-30"), titular, null)
                    .andExpect(status().isOk());
        }
        enviar(get(relatorios + "/razao").param("inicio", DATA).param("fim", "2026-11-30").param("contaId", caixa),
                titular, null).andExpect(status().isOk()).andExpect(jsonPath("$.conta.id").value(caixa));
        enviar(get(relatorios + "/bp").param("dataBase", "2026-11-30"), titular, null).andExpect(status().isOk());
    }

    @Test
    void integraEstoqueConciliacaoEFechamentosSemModuloPatrimonial() throws Exception {
        Sessao titular = entrar();
        Cenario c = empresa(titular);
        String estoque = c.empresa() + "/estoque";
        String produto = corpo(enviar(post(estoque + "/produtos"), titular,
                Map.of("codigo", "PEPS", "descricao", "Produto de integração", "unidade", "UN"))
                .andExpect(status().isCreated())).path("id").asString();
        enviar(get(estoque + "/produtos"), titular, null).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(produto));
        var operacao = new HashMap<String, Object>(Map.of("exercicioId", c.exercicioId(), "periodoId", c.periodoId(),
                "produtoId", produto, "data", DATA, "quantidade", "2", "valorUnitario", "5",
                "historico", "Operação de estoque", "contrapartidaId", c.conta("1.1.01.001")));
        enviar(post(estoque + "/compras"), titular, operacao).andExpect(status().isCreated())
                .andExpect(jsonPath("$.lancamentoId").isNotEmpty());
        operacao.put("quantidade", "1");
        operacao.put("valorUnitario", "9");
        String venda = corpo(enviar(post(estoque + "/vendas"), titular, operacao).andExpect(status().isCreated()))
                .path("movimentoId").asString();
        enviar(get(estoque + "/produtos/" + produto), titular, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.saldo.quantidade").isString()).andExpect(jsonPath("$.movimentos.length()").value(2))
                .andExpect(jsonPath("$.lotes[0].quantidadeRestante").value("1.000000"));
        enviar(get(estoque + "/posicao"), titular, null).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].produto.id").value(produto))
                .andExpect(jsonPath("$[0].saldo.quantidade").value("1.000000"))
                .andExpect(jsonPath("$[0].saldo.valor").value("5.00"));
        String alocacoes = estoque + "/produtos/" + produto + "/saidas/" + venda + "/alocacoes";
        enviar(get(alocacoes), titular, null).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].quantidade").value("1.000000"))
                .andExpect(jsonPath("$[0].valor").value("5.00"));
        Sessao estranho = entrar();
        enviar(get(estoque + "/posicao"), estranho, null).andExpect(status().isNotFound());
        enviar(get(alocacoes), estranho, null).andExpect(status().isNotFound());
        enviar(post(estoque + "/movimentos/" + venda + "/estornos"), titular,
                Map.of("periodoDestinoId", c.periodoId(), "data", "2026-11-02", "historico", "Reversão da venda"))
                .andExpect(status().isCreated());
        enviar(patch(estoque + "/produtos/" + produto), titular, Map.of("ativo", false))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ativo").value(false));

        // Patrimônio e Depreciação foram removidos (V22): as rotas saíram da lista permitida e são negadas.
        enviar(get(c.empresa() + "/patrimonio/ativos"), titular, null).andExpect(status().isForbidden());
        enviar(post(c.empresa() + "/patrimonio/depreciacao/processamentos"), titular,
                Map.of("exercicioId", c.exercicioId(), "periodoId", c.periodoId())).andExpect(status().isForbidden());
        enviar(get(c.exercicio() + "/conciliacao").param("dataBase", "2026-11-30"), titular, null)
                .andExpect(status().isOk());
        enviar(post(c.exercicio() + "/periodos/" + c.periodoId() + "/encerramento"), titular, null)
                .andExpect(status().isOk());
        enviar(post(c.exercicio() + "/encerramento"), titular, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.exercicioDestinoId").isNotEmpty());
    }

    @Test
    void importaMercadoriasComVinculoAAberturaQueTambemTemImobilizado() throws Exception {
        Sessao titular = entrar();
        Cenario c = empresa(titular);
        var saldos = List.of(
                Map.of("contaId", c.conta("1.1.03.001"), "tipo", "DEBITO", "valor", "10"),
                Map.of("contaId", c.conta("1.2.03.001"), "tipo", "DEBITO", "valor", "20"),
                Map.of("contaId", c.conta("3.1.001"), "tipo", "CREDITO", "valor", "30"));
        String abertura = corpo(enviar(post(c.exercicio() + "/saldos-iniciais"), titular,
                Map.of("periodoId", c.periodoId(), "data", DATA, "historico", "Migração", "saldos", saldos))
                .andExpect(status().isCreated())).path("lancamentoId").asString();
        String estoque = c.empresa() + "/estoque";
        String produto = corpo(enviar(post(estoque + "/produtos"), titular,
                Map.of("codigo", "MIG", "descricao", "Produto de migração", "unidade", "UN"))
                .andExpect(status().isCreated())).path("id").asString();
        enviar(post(estoque + "/saldos-iniciais"), titular, Map.of("aberturaId", abertura,
                "lotes", List.of(Map.of("produtoId", produto, "quantidade", "2", "custoUnitario", "5"))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$[0].lancamentoId").value(abertura));

    }

    @Test
    void validaCorposParametrosEConflitosCadastrais() throws Exception {
        Sessao titular = entrar();
        enviar(get(EMPRESAS + "/invalido"), titular, null).andExpect(status().isBadRequest());
        enviar(get(EMPRESAS).param("tamanho", "101"), titular, null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PAGINACAO_INVALIDA"));
        enviar(post(EMPRESAS), titular, Map.of("razaoSocial", "Empresa"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fieldErrors").isNotEmpty());
        enviar(get(BASE + "/auditoria/pessoal").param("tamanho", "101"), titular, null)
                .andExpect(status().isBadRequest());
        enviar(get(BASE + "/auditoria/pessoal").param("pagina", Integer.toString(Integer.MAX_VALUE)), titular, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.eventos").isEmpty());
        String cnpj = String.format("%014d", UUID.randomUUID().getMostSignificantBits() & 0x1FFFFFFFFFFFL);
        var dados = Map.of("razaoSocial", "Empresa com CNPJ", "cnpj", cnpj, "inicioEscrituracao", "2026-11");
        enviar(post(EMPRESAS), titular, dados).andExpect(status().isCreated());
        enviar(post(EMPRESAS), entrar(), dados).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CADASTRO_INDISPONIVEL"));
        enviar(get(BASE + "/auditoria/pessoal").param("inicio", "2026-11-20T12:00:00Z")
                        .param("fim", "2026-11-10T12:00:00Z"), titular, null)
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void cancelarRascunhoVazioLiberaFechamentoDaMesmaCompetencia() throws Exception {
        Sessao titular = entrar();
        Cenario c = empresa(titular);
        String lancamento = criarRascunho(titular, c);
        String fechamento = c.exercicio() + "/periodos/" + c.periodoId() + "/encerramento";

        enviar(get(lancamento), titular, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.partidas").isEmpty());
        enviar(post(fechamento), titular, null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLITO_ESTADO"));
        mvc.perform(delete(lancamento).session(titular.http())).andExpect(status().isForbidden());
        enviar(delete(lancamento), titular, null).andExpect(status().isNoContent());
        enviar(get(lancamento), titular, null).andExpect(status().isNotFound());
        enviar(delete(lancamento), titular, null).andExpect(status().isNotFound());
        enviar(post(fechamento), titular, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.periodoId").value(c.periodoId()));
    }

    @Test
    void cancelaRascunhoComPartidaPreservandoSaldosNumeracaoEAuditoria() throws Exception {
        Sessao titular = entrar();
        Cenario c = empresa(titular);
        String lancamento = criarRascunho(titular, c);
        String id = lancamento.substring(lancamento.lastIndexOf('/') + 1);
        enviar(post(lancamento + "/partidas"), titular, partida(c.conta("1.1.01.001"), "DEBITO"))
                .andExpect(status().isCreated());
        String diario = c.exercicio() + "/relatorios/diario";

        Sessao outro = entrar();
        enviar(delete(lancamento), outro, null).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RECURSO_INDISPONIVEL"));
        String anterior = enviar(get(diario).param("inicio", DATA).param("fim", DATA), titular, null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        enviar(delete(lancamento), titular, null).andExpect(status().isNoContent());
        String posterior = enviar(get(diario).param("inicio", DATA).param("fim", DATA), titular, null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(posterior)).isEqualTo(json.readTree(anterior));

        enviar(get(c.empresa() + "/auditoria").param("acao", "CANCELAR_RASCUNHO_MANUAL").param("entidadeId", id),
                titular, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.eventos.length()").value(1))
                .andExpect(jsonPath("$.eventos[0].entidadeId").value(id))
                .andExpect(jsonPath("$.eventos[0].usuarioId").value(titular.usuarioId()))
                .andExpect(jsonPath("$.eventos[0].anteriores.campos.exercicioId").value(c.exercicioId()))
                .andExpect(jsonPath("$.eventos[0].anteriores.campos.periodoId").value(c.periodoId()))
                .andExpect(jsonPath("$.eventos[0].anteriores.campos.quantidadePartidas").value("1"))
                .andExpect(jsonPath("$.eventos[0].anteriores.campos.partidas").doesNotExist())
                .andExpect(jsonPath("$.eventos[0].anteriores.partidas[0].contaId").value(c.conta("1.1.01.001")))
                .andExpect(jsonPath("$.eventos[0].anteriores.partidas[0].tipo").value("DEBITO"))
                .andExpect(jsonPath("$.eventos[0].anteriores.partidas[0].valor").value("10.25"));

        String confirmado = criarRascunho(titular, c);
        incluirPartidasBalanceadas(titular, c, confirmado);
        enviar(post(confirmado + "/confirmacao"), titular, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.numero").value(1));
        enviar(delete(confirmado), titular, null).andExpect(status().isConflict());

        String estorno = corpo(enviar(post(confirmado + "/estornos"), titular,
                Map.of("exercicioDestinoId", c.exercicioId(), "periodoDestinoId", c.periodoId(),
                        "data", DATA, "historico", "Estorno de teste")).andExpect(status().isCreated()))
                .path("id").asString();
        enviar(delete(c.empresa() + "/lancamentos/" + estorno), titular, null).andExpect(status().isConflict());
        enviar(delete(c.empresa() + "/estornos/" + estorno), titular, null).andExpect(status().isNoContent());
    }

    @Test
    void restauraCabecalhoEPartidasQuandoAuditoriaRejeitaCancelamento() throws Exception {
        Sessao titular = entrar();
        Cenario c = empresa(titular);
        String lancamento = criarRascunho(titular, c);
        incluirPartidasBalanceadas(titular, c, lancamento);
        UUID id = UUID.fromString(lancamento.substring(lancamento.lastIndexOf('/') + 1));
        var antes = corpo(enviar(get(lancamento), titular, null).andExpect(status().isOk()));

        jdbc.execute("""
                alter table auditoria_evento add constraint teste_bloquear_cancelamento_manual
                check (entidade_id is distinct from '%s'::uuid or acao <> 'CANCELAR_RASCUNHO_MANUAL') not valid
                """.formatted(id));
        try {
            enviar(delete(lancamento), titular, null).andExpect(status().isInternalServerError())
                    .andExpect(jsonPath("$.code").value("ERRO_INTERNO"));
            var depois = corpo(enviar(get(lancamento), titular, null).andExpect(status().isOk()));
            assertThat(depois).isEqualTo(antes);
            enviar(get(c.empresa() + "/auditoria").param("acao", "CANCELAR_RASCUNHO_MANUAL")
                            .param("entidadeId", id.toString()), titular, null)
                    .andExpect(status().isOk()).andExpect(jsonPath("$.eventos").isEmpty());
        } finally {
            jdbc.execute("alter table auditoria_evento drop constraint teste_bloquear_cancelamento_manual");
        }
        enviar(delete(lancamento), titular, null).andExpect(status().isNoContent());
    }

    @Test
    void serializaCancelamentoComConfirmacaoDoMesmoRascunho() throws Exception {
        Sessao titular = entrar();
        Cenario c = empresa(titular);
        String lancamento = criarRascunho(titular, c);
        incluirPartidasBalanceadas(titular, c, lancamento);
        var largada = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var cancelamento = executor.submit(() -> {
                largada.await();
                return enviar(delete(lancamento), titular, null).andReturn().getResponse().getStatus();
            });
            var confirmacao = executor.submit(() -> {
                largada.await();
                return enviar(post(lancamento + "/confirmacao"), titular, null).andReturn().getResponse().getStatus();
            });
            largada.countDown();

            int cancelado = cancelamento.get(15, TimeUnit.SECONDS);
            int confirmado = confirmacao.get(15, TimeUnit.SECONDS);
            if (cancelado == 204) {
                assertThat(confirmado).isEqualTo(404);
                enviar(get(lancamento), titular, null).andExpect(status().isNotFound());
            } else {
                assertThat(cancelado).isEqualTo(409);
                assertThat(confirmado).isEqualTo(200);
                enviar(get(lancamento), titular, null).andExpect(status().isOk())
                        .andExpect(jsonPath("$.lancamento.status").value("CONFIRMADO"))
                        .andExpect(jsonPath("$.lancamento.numero").value(1))
                        .andExpect(jsonPath("$.partidas.length()").value(2));
            }
        }
    }

    @Test
    void recuperaPartidaRemovidaNasDuasConsultasDepoisDoCancelamentoDoRascunho() throws Exception {
        Sessao titular = entrar();
        Sessao outro = entrar();
        Cenario c = empresa(titular);
        String lancamento = criarRascunho(titular, c);
        String lancamentoId = lancamento.substring(lancamento.lastIndexOf('/') + 1);
        String caixa = c.conta("1.1.01.001");
        String valor = "12345678901234567.89";
        String partidaId = corpo(enviar(post(lancamento + "/partidas"), titular,
                Map.of("contaId", caixa, "tipo", "DEBITO", "valor", valor, "historico", "Texto privado"))
                .andExpect(status().isCreated())).path("id").asString();

        String auditoria = c.empresa() + "/auditoria";
        evento(auditoria, titular, "CRIAR_RASCUNHO_MANUAL", lancamentoId)
                .andExpect(jsonPath("$.eventos[0].novos.campos.status").value("RASCUNHO"));
        evento(auditoria, titular, "INCLUIR_PARTIDA", partidaId)
                .andExpect(jsonPath("$.eventos[0].novos.campos.valor").value(valor));
        enviar(delete(lancamento + "/partidas/" + partidaId), titular, null).andExpect(status().isNoContent());
        enviar(delete(lancamento), titular, null).andExpect(status().isNoContent());
        enviar(get(lancamento), titular, null).andExpect(status().isNotFound());

        evento(auditoria, titular, "REMOVER_PARTIDA", partidaId)
                .andExpect(jsonPath("$.eventos[0].entidadeId").value(partidaId))
                .andExpect(jsonPath("$.eventos[0].empresaId").value(c.id()))
                .andExpect(jsonPath("$.eventos[0].usuarioId").value(titular.usuarioId()))
                .andExpect(jsonPath("$.eventos[0].ocorridoEm").isNotEmpty())
                .andExpect(jsonPath("$.eventos[0].anteriores.campos.lancamentoId").value(lancamentoId))
                .andExpect(jsonPath("$.eventos[0].anteriores.campos.exercicioId").value(c.exercicioId()))
                .andExpect(jsonPath("$.eventos[0].anteriores.campos.periodoId").value(c.periodoId()))
                .andExpect(jsonPath("$.eventos[0].anteriores.campos.contaId").value(caixa))
                .andExpect(jsonPath("$.eventos[0].anteriores.campos.tipo").value("DEBITO"))
                .andExpect(jsonPath("$.eventos[0].anteriores.campos.valor").value(valor))
                .andExpect(jsonPath("$.eventos[0].anteriores.campos.historico").doesNotExist());
        evento(BASE + "/auditoria/pessoal", titular, "REMOVER_PARTIDA", partidaId)
                .andExpect(jsonPath("$.eventos[0].usuarioId").value(titular.usuarioId()))
                .andExpect(jsonPath("$.eventos[0].anteriores.campos.valor").value(valor));
        evento(BASE + "/auditoria/pessoal", titular, "INCLUIR_PARTIDA", partidaId);
        enviar(get(auditoria).param("entidadeId", partidaId), outro, null).andExpect(status().isNotFound());
        enviar(get(BASE + "/auditoria/pessoal").param("entidadeId", partidaId), outro, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.eventos").isEmpty());
    }

    @Test
    void auditaAberturaConfirmacaoECicloDoEstornoManual() throws Exception {
        Sessao titular = entrar();
        Cenario c = empresa(titular);
        String auditoria = c.empresa() + "/auditoria";
        String aberturaId = corpo(enviar(post(c.exercicio() + "/saldos-iniciais"), titular,
                Map.of("periodoId", c.periodoId(), "data", DATA, "historico", "Saldos iniciais",
                        "saldos", List.of(partida(c.conta("1.1.01.001"), "DEBITO"),
                                partida(c.conta("3.1.001"), "CREDITO"))))
                .andExpect(status().isCreated())).path("lancamentoId").asString();
        evento(auditoria, titular, "REGISTRAR_SALDOS_INICIAIS", aberturaId)
                .andExpect(jsonPath("$.eventos[0].novos.campos.numeroContabil").value("1"))
                .andExpect(jsonPath("$.eventos[0].novos.campos.origem").value("ABERTURA"))
                .andExpect(jsonPath("$.eventos[0].novos.campos.status").value("CONFIRMADO"))
                .andExpect(jsonPath("$.eventos[0].novos.partidas.length()").value(2))
                .andExpect(jsonPath("$.eventos[0].novos.partidas[0].valor").value("10.25"));

        String original = criarRascunho(titular, c);
        String originalId = original.substring(original.lastIndexOf('/') + 1);
        incluirPartidasBalanceadas(titular, c, original);
        enviar(post(original + "/confirmacao"), titular, null).andExpect(status().isOk());
        evento(auditoria, titular, "CONFIRMAR_LANCAMENTO_MANUAL", originalId)
                .andExpect(jsonPath("$.eventos[0].anteriores.campos.status").value("RASCUNHO"))
                .andExpect(jsonPath("$.eventos[0].novos.campos.status").value("CONFIRMADO"))
                .andExpect(jsonPath("$.eventos[0].novos.campos.numeroContabil").value("2"));

        String cancelado = criarEstornoAuditado(titular, c, original);
        String comando = c.empresa() + "/estornos/" + cancelado;
        enviar(delete(comando), titular, null).andExpect(status().isNoContent());
        enviar(get(c.empresa() + "/lancamentos/" + cancelado), titular, null).andExpect(status().isNotFound());
        evento(auditoria, titular, "CRIAR_RASCUNHO_ESTORNO", cancelado)
                .andExpect(jsonPath("$.eventos[0].novos.campos.lancamentoOriginalId").value(originalId))
                .andExpect(jsonPath("$.eventos[0].novos.campos.status").value("RASCUNHO"));
        evento(auditoria, titular, "CANCELAR_RASCUNHO_ESTORNO", cancelado)
                .andExpect(jsonPath("$.eventos[0].anteriores.campos.lancamentoOriginalId").value(originalId))
                .andExpect(jsonPath("$.eventos[0].anteriores.campos.lancamentoEstornoId").value(cancelado))
                .andExpect(jsonPath("$.eventos[0].anteriores.campos.periodoId").value(c.periodoId()))
                .andExpect(jsonPath("$.eventos[0].anteriores.partidas.length()").value(2))
                .andExpect(jsonPath("$.eventos[0].anteriores.partidas[0].id").isNotEmpty())
                .andExpect(jsonPath("$.eventos[0].anteriores.partidas[0].valor").value("10.25"));

        String efetivado = criarEstornoAuditado(titular, c, original);
        String confirmar = c.empresa() + "/estornos/" + efetivado;
        enviar(post(confirmar + "/confirmacao"), titular, null).andExpect(status().isOk());
        evento(auditoria, titular, "CONFIRMAR_ESTORNO_MANUAL", efetivado)
                .andExpect(jsonPath("$.eventos[0].anteriores.campos.statusOriginal").value("CONFIRMADO"))
                .andExpect(jsonPath("$.eventos[0].novos.campos.statusOriginal").value("ESTORNADO"))
                .andExpect(jsonPath("$.eventos[0].novos.campos.numeroContabil").value("3"));
        enviar(delete(confirmar), titular, null).andExpect(status().isConflict());
    }

    @Test
    void auditaCadastroEAtividadeEfetivaDeProdutoEIdentificaAtributosEmpresariaisAlterados() throws Exception {
        Sessao titular = entrar();
        Sessao outro = entrar();
        Cenario c = empresa(titular);
        String auditoria = c.empresa() + "/auditoria";
        String produtos = c.empresa() + "/estoque/produtos";
        String id = corpo(enviar(post(produtos), titular, Map.of("codigo", "AUD-1", "descricao", "Produto fictício",
                "unidade", "UN")).andExpect(status().isCreated())).path("id").asString();
        evento(auditoria, titular, "CADASTRAR_PRODUTO", id)
                .andExpect(jsonPath("$.eventos[0].novos.campos.codigo").value("AUD-1"))
                .andExpect(jsonPath("$.eventos[0].novos.campos.descricao").value("Produto fictício"))
                .andExpect(jsonPath("$.eventos[0].novos.campos.unidade").value("UN"))
                .andExpect(jsonPath("$.eventos[0].novos.campos.ativo").value("true"));
        enviar(patch(produtos + "/" + id), titular, Map.of("ativo", false)).andExpect(status().isOk());
        enviar(patch(produtos + "/" + id), titular, Map.of("ativo", false)).andExpect(status().isOk());
        evento(auditoria, titular, "ALTERAR_ATIVIDADE_PRODUTO", id)
                .andExpect(jsonPath("$.eventos[0].anteriores.campos.ativo").value("true"))
                .andExpect(jsonPath("$.eventos[0].novos.campos.ativo").value("false"));
        enviar(patch(produtos + "/" + id), titular, Map.of("ativo", true)).andExpect(status().isOk());
        enviar(get(auditoria).param("acao", "ALTERAR_ATIVIDADE_PRODUTO").param("entidadeId", id), titular, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.eventos.length()").value(2));
        enviar(get(auditoria).param("entidadeId", id), outro, null).andExpect(status().isNotFound());
        enviar(get(BASE + "/auditoria/pessoal").param("entidadeId", id), outro, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.eventos").isEmpty());

        enviar(patch(c.empresa()), titular, Map.of("razaoSocial", "Nova razão", "nomeFantasia", "Nome privado"))
                .andExpect(status().isOk());
        evento(auditoria, titular, "ATUALIZAR_EMPRESA", c.id())
                .andExpect(jsonPath("$.eventos[0].novos.campos.razaoSocialAlterado").value("true"))
                .andExpect(jsonPath("$.eventos[0].novos.campos.nomeFantasiaAlterado").value("true"))
                .andExpect(jsonPath("$.eventos[0].novos.campos.cnpjAlterado").doesNotExist())
                .andExpect(jsonPath("$.eventos[0].novos.campos.nomeFantasia").doesNotExist());
    }

    @Test
    void reverteExclusoesCatalogoEConfirmacaoSeAAuditoriaFalhar() throws Exception {
        Sessao titular = entrar();
        Cenario c = empresa(titular);
        String original = criarRascunho(titular, c);
        incluirPartidasBalanceadas(titular, c, original);
        enviar(post(original + "/confirmacao"), titular, null).andExpect(status().isOk());
        String estorno = criarEstornoAuditado(titular, c, original);
        String caminhoEstorno = c.empresa() + "/lancamentos/" + estorno;
        var antesEstorno = corpo(enviar(get(caminhoEstorno), titular, null).andExpect(status().isOk()));
        String rascunho = criarRascunho(titular, c);
        incluirPartidasBalanceadas(titular, c, rascunho);
        var antesRascunho = corpo(enviar(get(rascunho), titular, null).andExpect(status().isOk()));
        String partida = antesRascunho.path("partidas").get(0).path("id").asString();
        String produtos = c.empresa() + "/estoque/produtos";
        String produto = corpo(enviar(post(produtos), titular, Map.of("codigo", "AUD-2", "descricao", "Produto",
                "unidade", "UN")).andExpect(status().isCreated())).path("id").asString();

        jdbc.execute("""
                alter table auditoria_evento add constraint teste_bloquear_auditoria_12a
                check (empresa_id is distinct from '%s'::uuid or acao not in
                    ('REMOVER_PARTIDA', 'CANCELAR_RASCUNHO_ESTORNO', 'ALTERAR_ATIVIDADE_PRODUTO',
                     'CONFIRMAR_LANCAMENTO_MANUAL')) not valid
                """.formatted(c.id()));
        try {
            enviar(delete(rascunho + "/partidas/" + partida), titular, null).andExpect(status().isInternalServerError());
            enviar(delete(c.empresa() + "/estornos/" + estorno), titular, null).andExpect(status().isInternalServerError());
            enviar(patch(produtos + "/" + produto), titular, Map.of("ativo", false))
                    .andExpect(status().isInternalServerError());
            enviar(post(rascunho + "/confirmacao"), titular, null).andExpect(status().isInternalServerError());
            assertThat(corpo(enviar(get(rascunho), titular, null).andExpect(status().isOk()))).isEqualTo(antesRascunho);
            assertThat(corpo(enviar(get(caminhoEstorno), titular, null).andExpect(status().isOk()))).isEqualTo(antesEstorno);
            enviar(get(produtos + "/" + produto), titular, null).andExpect(status().isOk())
                    .andExpect(jsonPath("$.produto.ativo").value(true));
            enviar(post(original + "/estornos"), titular, pedidoEstorno(c)).andExpect(status().isConflict());
        } finally {
            jdbc.execute("alter table auditoria_evento drop constraint teste_bloquear_auditoria_12a");
        }
        enviar(post(rascunho + "/confirmacao"), titular, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.numero").value(2));
    }

    @Test
    void exportaDocumentosIntegraisComReferenciasPaginacaoEFechamento() throws Exception {
        Sessao titular = entrar();
        Cenario c = empresa(titular);
        enviar(patch(c.empresa()), titular, Map.of("razaoSocial", "Companhia Fictícia Ação e Coração"))
                .andExpect(status().isOk());

        String primeiro = null;
        for (int i = 0; i < 55; i++) {
            String lancamento = criarRascunhoPdf(titular, c, "Registro confirmado %03d".formatted(i));
            if (i == 0) {
                primeiro = lancamento;
            }
            var debito = new HashMap<>(partida(c.conta("1.1.01.001"), "DEBITO"));
            if (i == 54) {
                debito.put("historico", "Início do detalhe longo\n" + "Descrição de conferência.\n".repeat(95)
                        + "Fim do detalhe longo");
            }
            enviar(post(lancamento + "/partidas"), titular, debito).andExpect(status().isCreated());
            enviar(post(lancamento + "/partidas"), titular, partida(c.conta("4.1.001"), "CREDITO"))
                    .andExpect(status().isCreated());
            enviar(post(lancamento + "/confirmacao"), titular, null).andExpect(status().isOk());
        }
        var estorno = corpo(enviar(post(primeiro + "/estornos"), titular,
                Map.of("exercicioDestinoId", c.exercicioId(), "periodoDestinoId", c.periodoId(),
                        "data", "2026-11-02", "historico", "Reversão conferida")).andExpect(status().isCreated()));
        enviar(post(c.empresa() + "/estornos/" + estorno.path("id").asString() + "/confirmacao"), titular, null)
                .andExpect(status().isOk());
        String rascunho = criarRascunhoPdf(titular, c, "Rascunho fictício sem escrituração");

        var historico = lerPdf(titular, c, "historico", Map.of(), "historico");
        assertThat(historico.paginas()).hasSizeGreaterThan(1);
        assertThat(historico.texto()).contains("Companhia Fictícia Ação e Coração", "Exercício 2026",
                "Registro confirmado 000", "Registro confirmado 054", "Rascunho fictício sem escrituração",
                "RASCUNHO", "Reversão conferida", "Fim do detalhe longo", primeiro.substring(primeiro.lastIndexOf('/') + 1));

        var filtros = Map.of("inicio", DATA, "fim", "2026-11-30");
        var diario = lerPdf(titular, c, "diario", filtros, "diario");
        assertThat(diario.paginas()).hasSizeGreaterThan(1);
        assertThat(diario.paginas().stream().filter(p -> p.contains("Conta contábil")).count()).isGreaterThan(2);
        assertThat(diario.texto()).contains("Livro Diário", "Registro confirmado 000", "Registro confirmado 054",
                "ESTORNADO", "Estorno de", "Reversão conferida", "Fim do detalhe longo", "574,00")
                .doesNotContain("Rascunho fictício sem escrituração");
        var diarioJson = corpo(enviar(get(c.exercicio() + "/relatorios/diario").param("inicio", DATA)
                .param("fim", "2026-11-30"), titular, null).andExpect(status().isOk()));
        assertThat(diarioJson.path("totalDebitos").asString()).isEqualTo("574.00");

        var razao = lerPdf(titular, c, "razao", filtros, "razao-integral");
        assertThat(razao.paginas()).hasSizeGreaterThan(1);
        assertThat(razao.paginas().stream().filter(p -> p.contains("1.1.01.001")).count()).isGreaterThan(1);
        assertThat(razao.texto()).contains("Livro Razão integral", "Saldo anterior", "Totais e saldo final",
                "Registro confirmado 000", "Registro confirmado 054", "Fim do detalhe longo");
        var filtrosConta = new HashMap<>(filtros);
        filtrosConta.put("contaId", c.conta("1.1.01.001"));
        assertThat(lerPdf(titular, c, "razao", filtrosConta, "razao-conta").texto())
                .contains("Livro Razão por conta", "1.1.01.001").doesNotContain("4.1.001");
        assertThat(lerPdf(titular, c, "balancete", filtros, "balancete").texto())
                .contains("Balancete de verificação", "Totais oficiais", "574,00");
        assertThat(lerPdf(titular, c, "bp", Map.of("dataBase", "2026-11-30"), "balanco-patrimonial").texto())
                .contains("Balanço Patrimonial", "Patrimônio Líquido", "553,50");
        assertThat(lerPdf(titular, c, "dre", filtros, "dre").texto())
                .contains("Demonstração do Resultado do Exercício", "RESULTADO LÍQUIDO", "553,50");

        enviar(delete(rascunho), titular, null).andExpect(status().isNoContent());
        enviar(post(c.exercicio() + "/periodos/" + c.periodoId() + "/encerramento"), titular, null)
                .andExpect(status().isOk());
        enviar(post(c.exercicio() + "/encerramento"), titular, null).andExpect(status().isOk());
        assertThat(lerPdf(titular, c, "diario", Map.of("inicio", DATA, "fim", "2026-12-31"), "diario-anual").texto())
                .contains("ENCERRAMENTO", "Encerramento anual de 2026", "ESTORNADO", "Reversão conferida");
    }

    @Test
    void aplicaSessaoEscopoEHistoricoArquivadoNosDownloads() throws Exception {
        Sessao titular = entrar();
        Cenario c = empresa(titular);
        String url = c.exercicio() + "/relatorios/diario/pdf";
        mvc.perform(get(url).accept(MediaType.APPLICATION_PDF)).andExpect(status().isUnauthorized());
        Sessao outro = entrar();
        var cruzado = enviar(get(url).param("inicio", DATA).param("fim", DATA).accept(MediaType.APPLICATION_PDF),
                outro, null).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RECURSO_INDISPONIVEL"));
        var inexistente = enviar(get(url.replace(c.exercicioId(), UUID.randomUUID().toString()))
                        .param("inicio", DATA).param("fim", DATA).accept(MediaType.APPLICATION_PDF), titular, null)
                .andExpect(status().isNotFound());
        assertThat(corpo(cruzado).path("detail")).isEqualTo(corpo(inexistente).path("detail"));
        enviar(get(url).param("inicio", "2025-11-01").param("fim", DATA).accept(MediaType.APPLICATION_PDF), titular, null)
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("REGRA_CONTABIL"));
        enviar(post(c.empresa() + "/arquivamento"), titular, Map.of("motivo", "Fim da demonstração"))
                .andExpect(status().isOk());
        var vazio = lerPdf(titular, c, "diario", Map.of("inicio", DATA, "fim", DATA), "diario-sem-movimento");
        assertThat(vazio.paginas()).hasSize(1);
        assertThat(vazio.texto()).contains("Nenhum lançamento escriturado", "0,00", "Página 1");
        assertThat(lerPdf(titular, c, "historico", Map.of(), null).texto()).contains("Nenhum lançamento no intervalo.");
    }

    @Test
    void preservaCentavosSinalEValorElevadoNoPdf() throws Exception {
        Sessao titular = entrar();
        Cenario c = empresa(titular);
        String lancamento = criarRascunhoPdf(titular, c, "Despesa acadêmica fictícia");
        String valor = "12345678901234567.89";
        enviar(post(lancamento + "/partidas"), titular,
                Map.of("contaId", c.conta("6.2.002"), "tipo", "DEBITO", "valor", valor))
                .andExpect(status().isCreated());
        enviar(post(lancamento + "/partidas"), titular,
                Map.of("contaId", c.conta("1.1.01.001"), "tipo", "CREDITO", "valor", valor))
                .andExpect(status().isCreated());
        enviar(post(lancamento + "/confirmacao"), titular, null).andExpect(status().isOk());
        var filtros = Map.of("inicio", DATA, "fim", DATA);
        assertThat(lerPdf(titular, c, "dre", filtros, "dre-valor-elevado").texto())
                .contains("-12.345.678.901.234.567,89");
        assertThat(lerPdf(titular, c, "diario", filtros, null).texto())
                .contains("12.345.678.901.234.567,89");
    }

    private String criarRascunhoPdf(Sessao titular, Cenario c, String historico) throws Exception {
        return enviar(post(c.empresa() + "/lancamentos"), titular,
                Map.of("exercicioId", c.exercicioId(), "periodoId", c.periodoId(), "data", DATA, "historico", historico))
                .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");
    }

    private PdfLido lerPdf(Sessao titular, Cenario c, String relatorio, Map<String, String> filtros, String amostra)
            throws Exception {
        var requisicao = get(c.exercicio() + "/relatorios/" + relatorio + "/pdf").accept(MediaType.APPLICATION_PDF);
        filtros.forEach(requisicao::param);
        var resposta = enviar(requisicao, titular, null).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.matchesPattern("attachment; filename=\"sysfati-" + relatorio
                                + "-[a-z0-9-]+\\.pdf\"")))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.matchesPattern(".*[0-9a-f]{8}-[0-9a-f]{4}-.*"))))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andReturn().getResponse();
        byte[] bytes = resposta.getContentAsByteArray();
        List<String> paginas = new ArrayList<>();
        try (var leitor = new PdfReader(bytes)) {
            assertThat(leitor.getNumberOfPages()).isPositive();
            assertThat(leitor.getInfo().get("Creator")).isEqualTo("SysFati");
            assertThat(leitor.getInfo().get("Author")).isEqualTo("SysFati");
            assertThat(leitor.getInfo().get("Subject")).isEqualTo("SysFati — Sistema Contábil");
            assertThat(leitor.getInfo().get("Title")).isNotBlank();
            var extrator = new PdfTextExtractor(leitor);
            for (int i = 1; i <= leitor.getNumberOfPages(); i++) {
                String pagina = extrator.getTextFromPage(i).replaceAll("\\s+", " ").strip();
                assertThat(pagina).contains("Página " + i);
                paginas.add(pagina);
            }
        }
        if (amostra != null) {
            Path dir = Files.createDirectories(Path.of("target", "amostras-pdf"));
            Files.write(dir.resolve(amostra + ".pdf"), bytes);
        }
        return new PdfLido(paginas);
    }

    private record PdfLido(List<String> paginas) {
        String texto() {
            return String.join(" ", paginas);
        }
    }

    private String criarRascunho(Sessao titular, Cenario c) throws Exception {
        return enviar(post(c.empresa() + "/lancamentos"), titular, rascunho(c))
                .andExpect(status().isCreated()).andReturn().getResponse().getHeader("Location");
    }

    private ResultActions evento(String caminho, Sessao titular, String acao, String entidadeId) throws Exception {
        return enviar(get(caminho).param("acao", acao).param("entidadeId", entidadeId), titular, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.eventos.length()").value(1));
    }

    private String criarEstornoAuditado(Sessao titular, Cenario c, String original) throws Exception {
        return corpo(enviar(post(original + "/estornos"), titular, pedidoEstorno(c)).andExpect(status().isCreated()))
                .path("id").asString();
    }

    private static Map<String, String> pedidoEstorno(Cenario c) {
        return Map.of("exercicioDestinoId", c.exercicioId(), "periodoDestinoId", c.periodoId(),
                "data", DATA, "historico", "Estorno de teste");
    }

    private void incluirPartidasBalanceadas(Sessao titular, Cenario c, String lancamento) throws Exception {
        enviar(post(lancamento + "/partidas"), titular, partida(c.conta("1.1.01.001"), "DEBITO"))
                .andExpect(status().isCreated());
        enviar(post(lancamento + "/partidas"), titular, partida(c.conta("4.1.001"), "CREDITO"))
                .andExpect(status().isCreated());
    }

    private Cenario empresa(Sessao sessao) throws Exception {
        return empresa(sessao, "2026-11");
    }

    private Cenario empresa(Sessao sessao, String inicio) throws Exception {
        var empresa = corpo(enviar(post(EMPRESAS), sessao, Map.of("razaoSocial", "Empresa de teste",
                "inicioEscrituracao", inicio)).andExpect(status().isCreated()));
        String id = empresa.path("id").asString();
        String caminho = EMPRESAS + "/" + id;
        var exercicios = corpo(enviar(get(caminho + "/exercicios"), sessao, null).andExpect(status().isOk()));
        String exercicio = exercicios.path("itens").get(0).path("id").asString();
        var periodos = corpo(enviar(get(caminho + "/exercicios/" + exercicio + "/periodos"), sessao, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].mes").value(Integer.parseInt(inicio.substring(5)))));
        var plano = corpo(enviar(get(caminho + "/plano-contas"), sessao, null).andExpect(status().isOk()));
        Map<String, String> contas = new HashMap<>();
        plano.path("contas").forEach(conta -> contas.put(conta.path("codigo").asString(), conta.path("id").asString()));
        return new Cenario(id, exercicio, periodos.get(0).path("id").asString(), contas);
    }

    private Sessao entrar() throws Exception {
        String email = UUID.randomUUID() + "@sysfati.test";
        Token cadastro = token(null);
        mvc.perform(post(BASE + "/auth/cadastro").session(cadastro.http()).header(cadastro.header(), cadastro.valor())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(
                                Map.of("nome", "Titular", "email", email, "senha", SENHA))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.senha").doesNotExist());
        Token antesLogin = token(cadastro.http());
        var login = mvc.perform(post(BASE + "/auth/login").session(antesLogin.http())
                        .header(antesLogin.header(), antesLogin.valor()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("email", email, "senha", SENHA))))
                .andExpect(status().isOk());
        String id = corpo(login).path("usuarioId").asString();
        Token atual = token((MockHttpSession) login.andReturn().getRequest().getSession(false));
        mvc.perform(get(BASE + "/auth/me").session(atual.http())).andExpect(status().isOk())
                .andExpect(jsonPath("$.usuarioId").value(id)).andExpect(jsonPath("$.senhaHash").doesNotExist());
        return new Sessao(atual.http(), atual.header(), atual.valor(), id);
    }

    private Token token(MockHttpSession sessao) throws Exception {
        var requisicao = get(BASE + "/auth/csrf");
        if (sessao != null) {
            requisicao.session(sessao);
        }
        var resposta = mvc.perform(requisicao).andExpect(status().isOk());
        var token = corpo(resposta);
        return new Token((MockHttpSession) resposta.andReturn().getRequest().getSession(false),
                token.path("headerName").asString(), token.path("token").asString());
    }

    private ResultActions enviar(MockHttpServletRequestBuilder requisicao, Sessao sessao, Object corpo) throws Exception {
        requisicao.session(sessao.http()).header(sessao.header(), sessao.csrf());
        if (corpo != null) {
            requisicao.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(corpo));
        }
        return mvc.perform(requisicao);
    }

    private JsonNode corpo(ResultActions resposta) throws Exception {
        return json.readTree(resposta.andReturn().getResponse().getContentAsByteArray());
    }

    private static Map<String, Object> rascunho(Cenario c) {
        return Map.of("exercicioId", c.exercicioId(), "periodoId", c.periodoId(),
                "data", DATA, "historico", "Lançamento MVC");
    }

    private static Map<String, String> partida(String conta, String tipo) {
        return Map.of("contaId", conta, "tipo", tipo, "valor", "10.25");
    }

    private record Token(MockHttpSession http, String header, String valor) {}
    private record Sessao(MockHttpSession http, String header, String csrf, String usuarioId) {}

    private record Cenario(String id, String exercicioId, String periodoId, Map<String, String> contas) {
        String empresa() {
            return EMPRESAS + "/" + id;
        }

        String exercicio() {
            return empresa() + "/exercicios/" + exercicioId;
        }

        String conta(String codigo) {
            return contas.get(codigo);
        }
    }
}
