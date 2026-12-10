package br.com.sysfati.security;

import br.com.sysfati.demo.ConfiguracaoDemonstracao;
import br.com.sysfati.demo.LimpezaDemonstracao;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static br.com.sysfati.security.AutenticacaoController.BASE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Perfil de demonstração sobre o banco de teste isolado: contas temporárias, dados fictícios, isolamento entre
 * visitantes, cotas, expiração e limpeza transacional.
 */
@ActiveProfiles({"test", "demo"})
@SpringBootTest(properties = {
        "sysfati.autenticacao.cadastros-por-minuto=1000",
        "sysfati.autenticacao.posts-por-minuto=10000",
        "sysfati.demo.max-contas-ativas=6",
        "sysfati.demo.max-contas-por-hora=1000",
        "sysfati.demo.limpeza-inicial=PT10H"})
@AutoConfigureMockMvc
class DemonstracaoWebTest {

    private static final String API = "/api/v1";
    private static final AtomicInteger ENDERECO = new AtomicInteger(1);

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JsonMapper json;
    @Autowired private LimpezaDemonstracao limpeza;
    @Autowired private ConfiguracaoDemonstracao config;

    private record Visitante(MockHttpSession sessao, UUID usuarioId, UUID empresaId) {}

    @BeforeEach
    @AfterEach
    void removerContasDeDemonstracao() {
        expirarTodas();
        while (limpeza.excluirExpiradas() > 0) {
            // Repete até não restar conta de demonstração no banco de teste.
        }
    }

    @Test
    void criaContaTemporariaComEscrituracaoFicticiaCompleta() throws Exception {
        Visitante visitante = iniciar(novoEndereco());

        assertThat(jdbc.queryForObject("select email from usuario where id = ?", String.class, visitante.usuarioId()))
                .startsWith(ConfiguracaoDemonstracao.PREFIXO_EMAIL).endsWith(ConfiguracaoDemonstracao.DOMINIO_EMAIL);
        assertThat(jdbc.queryForObject("select cnpj from empresa where id = ?", String.class, visitante.empresaId()))
                .isNull();
        assertThat(jdbc.queryForObject("""
                select count(*) from lancamento_contabil where empresa_id = ? and status = 'CONFIRMADO'
                """, Integer.class, visitante.empresaId())).isEqualTo(5);
        assertThat(jdbc.queryForObject("""
                select sum(case when p.tipo = 'DEBITO' then p.valor else -p.valor end)
                from partida_contabil p join lancamento_contabil l on l.id = p.lancamento_id where l.empresa_id = ?
                """, BigDecimal.class, visitante.empresaId())).isEqualByComparingTo("0");
        assertThat(saldo(visitante.empresaId(), "1.1.03.001")).isEqualByComparingTo("96.00");
        assertThat(saldo(visitante.empresaId(), "5.1.001")).isEqualByComparingTo("124.00");
        assertThat(saldo(visitante.empresaId(), "4.1.001")).isEqualByComparingTo("-240.00");
        assertThat(saldo(visitante.empresaId(), "1.1.01.001")).isEqualByComparingTo("9990.00");
        assertThat(jdbc.queryForObject("""
                select sum(quantidade_restante) from lote_estoque where empresa_id = ?
                """, BigDecimal.class, visitante.empresaId())).isEqualByComparingTo("8");

        mvc.perform(get(BASE + "/me").session(visitante.sessao())).andExpect(status().isOk())
                .andExpect(jsonPath("$.nome").value("Visitante da demonstração"));
        mvc.perform(get(API + "/empresas/" + visitante.empresaId() + "/estoque/posicao").session(visitante.sessao()))
                .andExpect(status().isOk());
    }

    @Test
    void visitantesFicamIsoladosUnsDosOutros() throws Exception {
        Visitante a = iniciar(novoEndereco());
        Visitante b = iniciar(novoEndereco());
        assertThat(a.usuarioId()).isNotEqualTo(b.usuarioId());

        JsonNode empresasA = lerJson(mvc.perform(get(API + "/empresas").session(a.sessao()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(empresasA.get("itens").size()).isEqualTo(1);
        assertThat(empresasA.get("itens").get(0).get("id").asString()).isEqualTo(a.empresaId().toString());

        int consulta = mvc.perform(get(API + "/empresas/" + b.empresaId()).session(a.sessao()))
                .andReturn().getResponse().getStatus();
        assertThat(consulta).isIn(403, 404);
        int estoque = mvc.perform(get(API + "/empresas/" + b.empresaId() + "/estoque/posicao").session(a.sessao()))
                .andReturn().getResponse().getStatus();
        assertThat(estoque).isIn(403, 404);
        int relatorio = mvc.perform(get(API + "/empresas/" + b.empresaId() + "/lancamentos").param("exercicioId",
                exercicio(b.empresaId()).toString()).session(a.sessao()))
                .andReturn().getResponse().getStatus();
        assertThat(relatorio).isIn(403, 404);
        int escrita = mvc.perform(escrever(post(API + "/empresas/" + b.empresaId() + "/estoque/produtos"), a,
                "{\"codigo\":\"X-1\",\"descricao\":\"Invasão\",\"unidade\":\"UN\"}")).andReturn().getResponse().getStatus();
        assertThat(escrita).isIn(403, 404);
        assertThat(jdbc.queryForObject("select count(*) from produto_estoque where empresa_id = ?", Integer.class,
                b.empresaId())).isEqualTo(1);
        int arquivamento = mvc.perform(escrever(post(API + "/empresas/" + b.empresaId() + "/arquivamento"), a,
                "{\"motivo\":\"teste\"}")).andReturn().getResponse().getStatus();
        assertThat(arquivamento).isIn(403, 404);
        assertThat(jdbc.queryForObject("select ativa from empresa where id = ?", Boolean.class, b.empresaId())).isTrue();
    }

    @Test
    void cadastroManualFechadoESaudeSemDetalhesInternos() throws Exception {
        mvc.perform(post(BASE + "/cadastro").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"nome\":\"X\",\"email\":\"x@example.test\",\"senha\":\"senha-muito-longa-123\"}"))
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(401, 403));
        assertThat(jdbc.queryForObject("select count(*) from usuario where email = 'x@example.test'", Integer.class))
                .isZero();
        String saude = mvc.perform(get(API + "/saude")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(lerJson(saude).propertyNames()).containsExactly("status");
        assertThat(lerJson(saude).get("status").asString()).isEqualTo("UP");
        mvc.perform(get(BASE + "/demo")).andExpect(status().isOk())
                .andExpect(jsonPath("$.ativo").value(true))
                .andExpect(jsonPath("$.validadeHoras").value(24))
                .andExpect(jsonPath("$.desenvolvedora").value("Emillyn Panserini"))
                .andExpect(jsonPath("$.github").value("https://github.com/EmillynPanserini"));
        mvc.perform(post(BASE + "/demo")).andExpect(status().isForbidden());
    }

    @Test
    void limitaContasPorEnderecoEGlobalmente() throws Exception {
        String endereco = novoEndereco();
        for (int i = 0; i < config.maxContasPorEnderecoPorHora(); i++) {
            iniciar(endereco);
        }
        mvc.perform(post(BASE + "/demo").with(csrf()).with(endereco(endereco)))
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("LIMITE_DEMONSTRACAO"));

        int restantes = config.maxContasAtivas() - contarContas();
        for (int i = 0; i < restantes; i++) {
            iniciar(novoEndereco());
        }
        mvc.perform(post(BASE + "/demo").with(csrf()).with(endereco(novoEndereco())))
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("DEMONSTRACAO_LOTADA"));
        assertThat(contarContas()).isEqualTo(config.maxContasAtivas());
    }

    @Test
    void limitaEmpresasPorVisitante() throws Exception {
        Visitante visitante = iniciar(novoEndereco());
        String corpo = "{\"razaoSocial\":\"Empresa Exemplo\",\"inicioEscrituracao\":\"" + YearMonth.now() + "\"}";
        for (int i = 1; i < config.maxEmpresasPorConta(); i++) {
            mvc.perform(escrever(post(API + "/empresas"), visitante, corpo)).andExpect(status().isCreated());
        }
        mvc.perform(escrever(post(API + "/empresas"), visitante, corpo))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LIMITE_DEMONSTRACAO"));
        assertThat(jdbc.queryForObject("select count(*) from empresa where usuario_id = ?", Integer.class,
                visitante.usuarioId())).isEqualTo(config.maxEmpresasPorConta());
    }

    @Test
    void contaExpiradaPerdeASessaoEALimpezaExcluiSomenteElaComTravasRestauradas() throws Exception {
        Visitante expirada = iniciar(novoEndereco());
        Visitante ativa = iniciar(novoEndereco());
        // Um estorno e uma conta com hierarquia exercitam as dependências da exclusão.
        jdbc.update("update usuario set criado_em = now() - interval '25 hours' where id = ?", expirada.usuarioId());

        mvc.perform(get(BASE + "/me").session(expirada.sessao())).andExpect(status().isUnauthorized());
        mvc.perform(get(BASE + "/me").session(ativa.sessao())).andExpect(status().isOk());

        assertThat(limpeza.excluirExpiradas()).isEqualTo(1);
        for (String tabela : List.of("lancamento_contabil", "periodo_contabil", "exercicio_contabil", "plano_contas",
                "produto_estoque", "movimento_estoque", "lote_estoque", "alocacao_estoque", "auditoria_evento")) {
            assertThat(jdbc.queryForObject("select count(*) from " + tabela + " where empresa_id = ?", Integer.class,
                    expirada.empresaId())).as(tabela).isZero();
        }
        assertThat(jdbc.queryForObject("select count(*) from usuario where id = ?", Integer.class,
                expirada.usuarioId())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from auditoria_evento where usuario_id = ?", Integer.class,
                expirada.usuarioId())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from lancamento_contabil where empresa_id = ?", Integer.class,
                ativa.empresaId())).isEqualTo(5);

        assertThat(jdbc.queryForList("""
                select tgenabled from pg_trigger where tgname in ('trg_auditoria_imutavel',
                'trg_partida_somente_em_rascunho', 'trg_validar_transicao_lancamento',
                'trg_proteger_calendario_periodos', 'trg_proteger_ordem_exercicios')
                """, String.class)).hasSize(5).containsOnly("O");
        assertThatThrownBy(() -> jdbc.update("delete from lancamento_contabil where empresa_id = ?", ativa.empresaId()))
                .hasMessageContaining("não podem ser excluídos");
        assertThatThrownBy(() -> jdbc.update("delete from auditoria_evento where usuario_id = ?", ativa.usuarioId()))
                .isInstanceOf(Exception.class);
    }

    @Test
    void limpezaFalhaPorInteiroSemDeixarTravasDesligadas() {
        // Sem conta expirada a limpeza não toca em nada nem desliga travas.
        assertThat(limpeza.excluirExpiradas()).isZero();
        assertThat(jdbc.queryForList("""
                select tgenabled from pg_trigger where tgname = 'trg_auditoria_imutavel'
                """, String.class)).containsOnly("O");
    }

    private Visitante iniciar(String endereco) throws Exception {
        var resultado = mvc.perform(post(BASE + "/demo").with(csrf()).with(endereco(endereco)))
                .andExpect(status().isCreated()).andReturn();
        UUID usuarioId = UUID.fromString(lerJson(resultado.getResponse().getContentAsString()).get("usuarioId").asString());
        UUID empresaId = jdbc.queryForObject("select id from empresa where usuario_id = ?", UUID.class, usuarioId);
        return new Visitante((MockHttpSession) resultado.getRequest().getSession(false), usuarioId, empresaId);
    }

    private MockHttpServletRequestBuilder escrever(MockHttpServletRequestBuilder requisicao, Visitante visitante,
                                                   String corpo) {
        return requisicao.session(visitante.sessao()).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(corpo);
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor endereco(String endereco) {
        return requisicao -> {
            requisicao.setRemoteAddr(endereco);
            return requisicao;
        };
    }

    private static String novoEndereco() {
        int n = ENDERECO.getAndIncrement();
        return "198.51." + (100 + n / 250) + "." + (1 + n % 250);
    }

    private BigDecimal saldo(UUID empresaId, String codigo) {
        return jdbc.queryForObject("""
                select coalesce(sum(case when p.tipo = 'DEBITO' then p.valor else -p.valor end), 0)
                from partida_contabil p join lancamento_contabil l on l.id = p.lancamento_id
                join conta_contabil c on c.id = p.conta_contabil_id
                where l.empresa_id = ? and l.status = 'CONFIRMADO' and c.codigo = ?
                """, BigDecimal.class, empresaId, codigo);
    }

    private UUID exercicio(UUID empresaId) {
        return jdbc.queryForObject("select id from exercicio_contabil where empresa_id = ?", UUID.class, empresaId);
    }

    private int contarContas() {
        return jdbc.queryForObject("select count(*) from usuario where email like ?", Integer.class,
                "%" + ConfiguracaoDemonstracao.DOMINIO_EMAIL);
    }

    private void expirarTodas() {
        jdbc.update("update usuario set criado_em = now() - interval '48 hours' where email like ?",
                "%" + ConfiguracaoDemonstracao.DOMINIO_EMAIL);
    }

    private JsonNode lerJson(String texto) {
        return json.readTree(texto);
    }
}
