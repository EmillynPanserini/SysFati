package br.com.sysfati.security;

import br.com.sysfati.application.contabil.dto.EmpresaCadastrada.Dados;
import br.com.sysfati.application.contabil.service.EmpresaService;
import br.com.sysfati.domain.contabil.entity.Usuario;
import br.com.sysfati.domain.contabil.repository.UsuarioRepository;
import jakarta.persistence.EntityManager;
import jakarta.servlet.ServletContext;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import static br.com.sysfati.security.AutenticacaoController.BASE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ActiveProfiles("test")
@SpringBootTest
@AutoConfigureMockMvc
@Import(AutenticacaoWebTest.ConfiguracaoRelogio.class)
class AutenticacaoWebTest {

    private static final AtomicInteger IPS = new AtomicInteger();
    private static final String SENHA = "  frase contábil de teste ".repeat(4) + " ";
    private static final String NOVA_SENHA = "outra frase contábil de integração";
    private String ip;

    @Autowired private MockMvc mvc;
    @Autowired private JsonMapper json;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager em;
    @Autowired private PasswordEncoder encoder;
    @Autowired private UsuarioRepository usuarios;
    @Autowired private UsuarioService cadastro;
    @Autowired private EmpresaService empresas;
    @Autowired private PlatformTransactionManager transacoes;
    @Autowired private DataSource datasource;
    @Autowired private RelogioTeste relogio;
    @Autowired private LimiteAutenticacao limite;
    @Autowired private ConfiguracaoLimitesAutenticacao configLimites;

    @TestConfiguration(proxyBeanMethods = false)
    static class ConfiguracaoRelogio {
        @Bean
        @Primary
        RelogioTeste relogioTeste() {
            return new RelogioTeste();
        }
    }

    static final class RelogioTeste implements LongSupplier {
        private final AtomicLong nanos = new AtomicLong();

        @Override
        public long getAsLong() {
            return nanos.get();
        }

        void avancarSegundos(long segundos) {
            nanos.addAndGet(TimeUnit.SECONDS.toNanos(segundos));
        }
    }

    @BeforeEach
    void separarOrigens() {
        ip = "192.0.2." + IPS.incrementAndGet();
    }

    @Test
    @Transactional
    void cadastraComHashAdaptativoNormalizaEmailEIgnoraCamposProtegidos() throws Exception {
        UUID forjado = UUID.randomUUID();
        String email = email();
        var resposta = enviar("/cadastro", Map.of("nome", "  Titular  ", "email",
                " " + email.toUpperCase(Locale.ROOT) + " ", "senha", SENHA, "id", forjado,
                "usuarioId", forjado, "ativo", false, "administrador", true), token(null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.nome").value("Titular"))
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.senha").doesNotExist())
                .andExpect(jsonPath("$.senhaHash").doesNotExist());
        UUID id = id(resposta);
        assertThat(id).isNotEqualTo(forjado);
        var usuario = usuarios.findById(id).orElseThrow();
        assertThat(usuario.isAtivo()).isTrue();
        String hash = usuario.getSenhaHash();
        assertThat(hash).startsWith("{sysfati-pbkdf2-v1}").doesNotContain(SENHA);
        assertThat(encoder.matches(SENHA, hash)).isTrue();
        assertThat(encoder.matches(SENHA.strip(), hash)).isFalse();
        assertThat(eventos(id, "CADASTRAR_USUARIO")).isEqualTo(1);
    }



    @Test
    @Transactional
    void rejeitaCadastroInvalidoEDuplicadoSemExporCredenciais() throws Exception {
        Csrf csrf = token(null);
        enviar("/cadastro", Map.of("nome", "", "email", "inválido", "senha", SENHA), csrf)
                .andExpect(status().is(422));
        enviar("/cadastro", Map.of("nome", "Titular", "email", "inválido", "senha", SENHA), csrf)
                .andExpect(status().is(422));
        enviar("/cadastro", Map.of("nome", "Titular", "email", email(), "senha", "curta"), csrf)
                .andExpect(status().is(422));
        String email = email();
        cadastrar(email);
        var resposta = enviar("/cadastro", Map.of("nome", "Outro", "email", email.toUpperCase(Locale.ROOT),
                "senha", SENHA), csrf).andExpect(status().isConflict()).andReturn().getResponse();
        assertThat(resposta.getContentAsString()).doesNotContain(email, SENHA, "senhaHash");
        assertThat(jdbc.queryForObject("select count(*) from usuario where lower(email) = ?", Long.class, email))
                .isEqualTo(1);
    }

    @Test
    @Transactional
    void autenticaPersisteIdentidadeERotacionaSessaoETokenAteLogout() throws Exception {
        String email = email();
        UUID id = cadastrar(email);
        Csrf antes = token(null);
        String sessaoAnterior = antes.sessao().getId();

        var login = enviar("/login", Map.of("email", email.toUpperCase(Locale.ROOT), "senha", SENHA), antes)
                .andExpect(status().isOk()).andExpect(authenticated());
        assertThat(id(login)).isEqualTo(id);
        var sessao = (MockHttpSession) login.andReturn().getRequest().getSession(false);
        assertThat(sessao.getId()).isNotEqualTo(sessaoAnterior);
        mvc.perform(get(BASE + "/me").session(sessao))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.usuarioId").value(id.toString()))
                .andExpect(jsonPath("$.senhaHash").doesNotExist());
        var contexto = (org.springframework.security.core.context.SecurityContext)
                sessao.getAttribute("SPRING_SECURITY_CONTEXT");
        assertThat(contexto.getAuthentication().getCredentials()).isNull();
        assertThat(((PrincipalAutenticado) contexto.getAuthentication().getPrincipal()).getPassword()).isNull();
        assertThat(eventos(id, "LOGIN_SUCESSO")).isEqualTo(1);

        mvc.perform(get(BASE + "/logout").session(sessao)).andExpect(status().isForbidden());
        enviar("/logout", null, new Csrf(sessao, antes.header(), antes.token())).andExpect(status().isForbidden());
        enviar("/logout", null, token(sessao)).andExpect(status().isNoContent())
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("SYSFATISESSION=")));
        assertThat(sessao.isInvalid()).isTrue();
        assertThat(eventos(id, "LOGOUT")).isEqualTo(1);
        mvc.perform(get(BASE + "/me")).andExpect(status().isUnauthorized());
        assertThat(token(null).sessao().getId()).isNotEqualTo(sessao.getId());
    }

    @Test
    @Transactional
    void autenticaBcryptLegadoSemTruncarEntradaAcimaDe72Bytes() throws Exception {
        String email = email();
        String senhaLegada = "á".repeat(36);
        String hashLegado = new BCryptPasswordEncoder().encode(senhaLegada);
        UUID id = usuarios.saveAndFlush(new Usuario("Usuário legado", email, hashLegado)).getId();
        Csrf csrf = token(null);
        enviar("/login", Map.of("email", email, "senha", senhaLegada + "x"), csrf)
                .andExpect(status().isUnauthorized());
        assertThat(id(enviar("/login", Map.of("email", email, "senha", senhaLegada), csrf)
                .andExpect(status().isOk()))).isEqualTo(id);
        assertThat(usuarios.findById(id).orElseThrow().getSenhaHash()).isEqualTo(hashLegado);
    }

    @Test
    @Transactional
    void rejeitaCredenciaisDeFormaGenericaEBloqueiaSessaoDeUsuarioInativo() throws Exception {
        String email = email();
        UUID id = cadastrar(email);
        MockHttpSession sessao = entrar(email, SENHA);
        jdbc.update("update usuario set ativo = false where id = ?", id);
        em.clear();

        mvc.perform(get(BASE + "/me").session(sessao)).andExpect(status().isUnauthorized());
        assertThat(sessao.isInvalid()).isTrue();

        long antes = eventos(null, "LOGIN_REJEITADO");
        Csrf csrf = token(null);
        for (String tentativa : new String[]{email, email()}) {
            enviar("/login", Map.of("email", tentativa, "senha", SENHA), csrf)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("CREDENCIAIS_INVALIDAS"))
                    .andExpect(jsonPath("$.detail").value("Credenciais inválidas."));
        }
        assertThat(eventos(null, "LOGIN_REJEITADO")).isEqualTo(antes + 2);
        assertThat(jdbc.queryForObject("""
                select count(*) from auditoria_evento
                where acao = 'LOGIN_REJEITADO'
                and (empresa_id is not null or usuario_id is not null or entidade_id is not null
                     or dados_anteriores is not null or dados_novos is not null)
                """, Long.class)).isZero();
    }

    @Test
    void protegeRecursosPrivadosEExigeCsrfNasRotasDeEscrita() throws Exception {
        mvc.perform(get(BASE + "/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/empresas")).andExpect(status().isUnauthorized());
        for (String rota : new String[]{"/cadastro", "/login", "/logout", "/senha"}) {
            mvc.perform(comOrigem(post(BASE + rota).contentType("application/json").content("{}")))
                    .andExpect(status().isForbidden());
        }
        enviar("/logout", null, token(null)).andExpect(status().isUnauthorized());
        mvc.perform(comOrigem(post(BASE + "/login").with(csrf().useInvalidToken().asHeader())
                .contentType("application/json").content("{}"))).andExpect(status().isForbidden());
    }

    @Test
    @Transactional
    void alteraSenhaSomenteDoPrincipalERevogaTodasAsSessoesAnteriores() throws Exception {
        String email = email();
        UUID titular = cadastrar(email);
        String emailAlheio = email();
        UUID outro = cadastrar(emailAlheio);
        MockHttpSession atual = entrar(email, SENHA);
        MockHttpSession anterior = entrar(email, SENHA);
        Csrf csrf = token(atual);
        var empresa = empresas.cadastrar(outro, new Dados("Empresa de outro titular", null, null), YearMonth.of(2026, 1));
        var quem = mvc.perform(get(BASE + "/me").session(atual).param("usuarioId", outro.toString())
                .header("X-Usuario-Id", outro.toString())).andExpect(status().isOk());
        assertThat(id(quem)).isEqualTo(titular);
        assertThatThrownBy(() -> empresas.consultar(empresa.id(), titular)).isInstanceOf(IllegalArgumentException.class);

        enviar("/senha", Map.of("senhaAtual", "senha errada", "novaSenha", NOVA_SENHA), csrf)
                .andExpect(status().isUnauthorized());
        var corpo = Map.of("senhaAtual", SENHA, "novaSenha", NOVA_SENHA, "usuarioId", outro.toString());
        mvc.perform(requisicao("/senha", corpo, csrf).param("usuarioId", outro.toString())
                        .header("X-Usuario-Id", outro.toString()))
                .andExpect(status().isNoContent());
        assertThat(atual.isInvalid()).isTrue();
        mvc.perform(get(BASE + "/me").session(anterior)).andExpect(status().isUnauthorized());
        assertThat(anterior.isInvalid()).isTrue();
        enviar("/login", Map.of("email", email, "senha", SENHA), token(null)).andExpect(status().isUnauthorized());
        assertThat(entrar(email, NOVA_SENHA)).isNotNull();
        assertThat(entrar(emailAlheio, SENHA)).isNotNull();
        assertThat(eventos(titular, "ALTERAR_SENHA")).isEqualTo(1);
        assertThat(eventos(outro, "ALTERAR_SENHA")).isZero();
    }

    @Test
    @Transactional
    void limitaTentativasPorEnderecoDeConexaoSemConfiarNoProxy() throws Exception {
        String email = email();
        cadastrar(email);
        Csrf csrf = token(null);
        for (int tentativa = 0; tentativa < 120; tentativa++) {
            // O cabeçalho forjado varia a cada chamada. A origem da conexão continua a mesma.
            mvc.perform(requisicao("/login", Map.of("email", email(), "senha", "senha incorreta"), csrf)
                    .header("X-Forwarded-For", "198.51.100." + tentativa))
                    .andExpect(status().isUnauthorized());
        }
        enviar("/login", Map.of("email", email, "senha", SENHA), csrf)
                .andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "60"));
        ip = "198.51.100.100";
        assertThat(entrar(email, SENHA)).isNotNull();
    }

    @Test
    @Transactional
    void admiteTrintaCadastrosELoginsReaisDeUmaTurmaNoMesmoIpEMinuto() throws Exception {
        var alunos = new LinkedHashMap<String, UUID>();
        for (int i = 0; i < 30; i++) {
            String email = email();
            alunos.put(email, cadastrar(email));
        }
        for (var aluno : alunos.entrySet()) {
            var sessao = entrar(aluno.getKey(), SENHA);
            mvc.perform(get(BASE + "/me").session(sessao))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.usuarioId").value(aluno.getValue().toString()));
        }
    }

    @Test
    @Transactional
    void limitaFalhasPorEmailNormalizadoEOrigemComExpiracaoESemEnumeracao() throws Exception {
        String conhecido = email();
        cadastrar(conhecido);
        String desconhecido = email();
        Csrf csrf = token(null);
        for (int i = 0; i < 4; i++) {
            enviar("/login", Map.of("email", conhecido, "senha", "errada"), csrf)
                    .andExpect(status().isUnauthorized());
        }
        // O login válido zera as falhas consecutivas, sem ocupar uma vaga de falha.
        entrar(conhecido, SENHA);
        for (String alvo : new String[]{conhecido, desconhecido}) {
            for (int i = 0; i < 5; i++) {
                mvc.perform(requisicao("/login", Map.of("email", alvo, "senha", "errada"), csrf)
                                .header("X-Forwarded-For", "198.51.100." + i))
                        .andExpect(status().isUnauthorized())
                        .andExpect(jsonPath("$.code").value("CREDENCIAIS_INVALIDAS"));
            }
            enviar("/login", Map.of("email", " " + alvo.toUpperCase(Locale.ROOT) + " ", "senha", SENHA), csrf)
                    .andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "60"));
        }
        relogio.avancarSegundos(59);
        enviar("/login", Map.of("email", conhecido, "senha", SENHA), csrf)
                .andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "1"));
        relogio.avancarSegundos(1);
        assertThat(entrar(conhecido, SENHA)).isNotNull();
        enviar("/login", Map.of("email", desconhecido, "senha", SENHA), csrf).andExpect(status().isUnauthorized());
    }

    @Test
    @Transactional
    void csrfInvalidoNaoConsomeCotaLegitimaDeLogin() throws Exception {
        String email = email();
        cadastrar(email);
        Csrf csrf = token(null);
        for (int i = 0; i < 120; i++) {
            enviar("/login", Map.of("email", email, "senha", SENHA),
                    new Csrf(csrf.sessao(), csrf.header(), "invalido")).andExpect(status().isForbidden());
        }
        assertThat(entrar(email, SENHA)).isNotNull();
    }

    @Test
    @Transactional
    void capacidadeOcupadaDevolve429NosTresFluxosEPermiteRetomar() throws Exception {
        String email = email();
        cadastrar(email);
        Csrf anonimo = token(null);
        Csrf autenticado = token(entrar(email, SENHA));
        int vagas = configLimites.operacoesSimultaneas();
        var ocupadas = new CountDownLatch(vagas);
        var liberar = new CountDownLatch(1);
        try (var threads = Executors.newFixedThreadPool(vagas)) {
            var trabalhadores = new ArrayList<Future<Boolean>>();
            for (int i = 0; i < vagas; i++) {
                trabalhadores.add(threads.submit(() -> {
                    try (var processamento = limite.reservarProcessamento()) {
                        ocupadas.countDown();
                        return liberar.await(30, TimeUnit.SECONDS);
                    }
                }));
            }
            try {
                assertThat(ocupadas.await(5, TimeUnit.SECONDS)).isTrue();
                for (int i = 0; i < 120; i++) {
                    enviar("/login", Map.of("email", email, "senha", SENHA), anonimo)
                            .andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "1"));
                }
                enviar("/cadastro", Map.of("nome", "Aluno", "email", email(), "senha", SENHA), anonimo)
                        .andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "1"));
                enviar("/senha", Map.of("senhaAtual", SENHA, "novaSenha", NOVA_SENHA), autenticado)
                        .andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "1"));
            } finally {
                liberar.countDown();
            }
            for (var trabalhador : trabalhadores) {
                assertThat(trabalhador.get(5, TimeUnit.SECONDS)).isTrue();
            }
        }
        assertThat(entrar(email, SENHA)).isNotNull();
    }

    @Test
    void rejeitaCorpoExcessivoComESemComprimentoDeclarado() throws Exception {
        Csrf csrf = token(null);
        var excessivo = Map.of("email", email(), "senha", "a".repeat(16_384));
        enviar("/login", excessivo, csrf).andExpect(status().is(413));
        var fragmentavel = new RequisicaoSemComprimento().uri(BASE + "/login").session(csrf.sessao())
                .header(csrf.header(), csrf.token()).contentType("application/json")
                .content(json.writeValueAsBytes(excessivo));
        mvc.perform(fragmentavel).andExpect(status().is(413));
        fragmentavel.content(json.writeValueAsBytes(Map.of("email", "invalido", "senha", "teste")));
        mvc.perform(fragmentavel).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("LOGIN_INVALIDO"));
    }

    private static final class RequisicaoSemComprimento
            extends AbstractMockHttpServletRequestBuilder<RequisicaoSemComprimento> {

        private RequisicaoSemComprimento() {
            super(HttpMethod.POST);
        }

        @Override
        protected MockHttpServletRequest createServletRequest(ServletContext contexto) {
            return new MockHttpServletRequest(contexto) {
                @Override
                public int getContentLength() {
                    return -1;
                }

                @Override
                public long getContentLengthLong() {
                    return -1;
                }
            };
        }
    }

    @Test
    @Transactional
    void bcryptLegadoComParametrosInvalidosFalhaComoCredencialGenerica() throws Exception {
        String formatoValido = new BCryptPasswordEncoder(4).encode(SENHA.substring(0, 20));
        for (String custo : new String[]{"03", "31", "99"}) {
            String email = email();
            String invalido = formatoValido.substring(0, 4) + custo + formatoValido.substring(6);
            UUID id = usuarios.saveAndFlush(new Usuario("Usuário legado", email, invalido)).getId();
            enviar("/login", Map.of("email", email, "senha", SENHA.substring(0, 20)), token(null))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("CREDENCIAIS_INVALIDAS"));
            assertThat(usuarios.findById(id).orElseThrow().getSenhaHash()).isEqualTo(invalido);
        }
    }

    @Test
    void reverteCadastroQuandoFalhaAEscritaDeAuditoria() {
        comSchema(schema -> {
            String email = email();
            executar(schema, () -> {
                jdbc.execute("""
                        alter table auditoria_evento add constraint bloquear_cadastro_teste
                        check (acao <> 'CADASTRAR_USUARIO')
                        """);
                return null;
            });
            assertThatThrownBy(() -> executar(schema, () -> cadastro.cadastrar(dados(email))))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasStackTraceContaining("bloquear_cadastro_teste");
            executar(schema, () -> {
                assertThat(usuarios.buscarPorEmailNormalizado(email)).isEmpty();
                assertThat(jdbc.queryForObject("select count(*) from auditoria_evento", Long.class)).isZero();
                return null;
            });
        });
    }

    @Test
    void garanteUnicidadeDeCadastroConcorrenteComVariacaoDeCaixa() {
        comSchema(schema -> {
            String email = email();
            CountDownLatch prontas = new CountDownLatch(2);
            try (var threads = Executors.newFixedThreadPool(2)) {
                var primeira = threads.submit(cadastrarEmParalelo(schema, email, prontas));
                var segunda = threads.submit(cadastrarEmParalelo(schema, email.toUpperCase(Locale.ROOT), prontas));
                assertThat(primeira.get(20, TimeUnit.SECONDS) ^ segunda.get(20, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
                throw new AssertionError(e);
            }
            executar(schema, () -> {
                assertThat(jdbc.queryForObject("select count(*) from usuario", Long.class)).isEqualTo(1);
                assertThat(eventos(usuarios.buscarPorEmailNormalizado(email).orElseThrow().getId(),
                        "CADASTRAR_USUARIO")).isEqualTo(1);
                return null;
            });
        });
    }

    private Callable<Boolean> cadastrarEmParalelo(String schema, String email, CountDownLatch prontas) {
        return () -> {
            prontas.countDown();
            assertThat(prontas.await(5, TimeUnit.SECONDS)).isTrue();
            try {
                executar(schema, () -> cadastro.cadastrar(dados(email)));
                return true;
            } catch (UsuarioService.CadastroIndisponivel e) {
                return false;
            }
        };
    }

    private void comSchema(Consumer<String> teste) {
        String schema = "sysfati_auth_" + UUID.randomUUID().toString().replace("-", "");
        try {
            Flyway.configure().dataSource(datasource).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration").load().migrate();
            teste.accept(schema);
        } finally {
            jdbc.execute("drop schema if exists " + schema + " cascade");
        }
    }

    private <T> T executar(String schema, Supplier<T> operacao) {
        var tx = new TransactionTemplate(transacoes);
        tx.setTimeout(18);
        return tx.execute(status -> {
            jdbc.execute("set local search_path to " + schema);
            jdbc.execute("set local statement_timeout = '12s'");
            return operacao.get();
        });
    }

    private static UsuarioService.Cadastro dados(String email) {
        return new UsuarioService.Cadastro("Titular", email, SENHA);
    }

    private static String email() {
        return UUID.randomUUID() + "@sysfati.test";
    }

    private UUID cadastrar(String email) throws Exception {
        return id(enviar("/cadastro", Map.of("nome", "Titular", "email", email, "senha", SENHA), token(null))
                .andExpect(status().isCreated()));
    }

    private MockHttpSession entrar(String email, String senha) throws Exception {
        return (MockHttpSession) enviar("/login", Map.of("email", email, "senha", senha), token(null))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }

    private UUID id(ResultActions resposta) throws Exception {
        return UUID.fromString(json.readTree(resposta.andReturn().getResponse().getContentAsByteArray())
                .path("usuarioId").asString());
    }

    private Csrf token(MockHttpSession sessao) throws Exception {
        var requisicao = comOrigem(get(BASE + "/csrf"));
        if (sessao != null) {
            requisicao.session(sessao);
        }
        var resultado = mvc.perform(requisicao).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andReturn();
        JsonNode corpo = json.readTree(resultado.getResponse().getContentAsByteArray());
        return new Csrf((MockHttpSession) resultado.getRequest().getSession(false),
                corpo.path("headerName").asString(), corpo.path("token").asString());
    }

    private ResultActions enviar(String rota, Map<String, ?> corpo, Csrf csrf) throws Exception {
        return mvc.perform(requisicao(rota, corpo, csrf));
    }

    private MockHttpServletRequestBuilder requisicao(String rota, Map<String, ?> corpo, Csrf csrf) {
        var req = comOrigem(post(BASE + rota).session(csrf.sessao()).header(csrf.header(), csrf.token())
                .with(request -> {
                    request.setRequestedSessionId(csrf.sessao().getId());
                    request.setRequestedSessionIdValid(true);
                    request.setRequestedSessionIdFromCookie(true);
                    return request;
                }));
        if (corpo != null) {
            req.contentType("application/json").content(json.writeValueAsBytes(corpo));
        }
        return req;
    }

    private MockHttpServletRequestBuilder comOrigem(MockHttpServletRequestBuilder requisicao) {
        return requisicao.with(request -> {
            request.setRemoteAddr(ip);
            return request;
        });
    }

    private long eventos(UUID id, String acao) {
        if (id == null) {
            return jdbc.queryForObject("""
                    select count(*) from auditoria_evento where usuario_id is null and acao = ?
                    """, Long.class, acao);
        }
        return jdbc.queryForObject("""
                select count(*) from auditoria_evento where usuario_id = ? and empresa_id is null and acao = ?
                """, Long.class, id, acao);
    }

    private record Csrf(MockHttpSession sessao, String header, String token) {}
}
