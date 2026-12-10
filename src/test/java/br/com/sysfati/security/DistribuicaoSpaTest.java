package br.com.sysfati.security;

import br.com.sysfati.domain.contabil.repository.UsuarioRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AutenticacaoController.class)
@ActiveProfiles("prod")
@Import({SegurancaWeb.class, DistribuicaoSpa.class})
class DistribuicaoSpaTest {

    private static final String ID = "4f12d737-b095-46ff-bd03-8b39db25e635";

    @Autowired private MockMvc mvc;
    @Autowired private Environment ambiente;
    @MockitoBean private UsuarioRepository repositorio;
    @MockitoBean private UsuarioService usuarios;
    @MockitoBean private Credenciais credenciais;
    @MockitoBean private AuditoriaAutenticacao auditoria;
    @MockitoBean private LimiteAutenticacao limite;

    /** Toda rota declarada no roteador React precisa abrir por link direto ou F5 (AUD-001). */
    @Test
    void encaminhaTodasAsRotasDoFrontend() throws Exception {
        var padrao = java.util.regex.Pattern.compile("path=\"(/[^\"]*)\"");
        try (var arquivos = java.nio.file.Files.walk(java.nio.file.Path.of("frontend", "src"))) {
            var rotas = arquivos.filter(a -> a.toString().endsWith(".tsx")).flatMap(a -> {
                try { return padrao.matcher(java.nio.file.Files.readString(a)).results().map(m -> m.group(1)); }
                catch (java.io.IOException ex) { throw new java.io.UncheckedIOException(ex); }
            }).distinct().toList();
            org.assertj.core.api.Assertions.assertThat(rotas).contains("/estoque/peps", "/relatorios");
            for (String rota : rotas) {
                mvc.perform(get(rota.replaceAll(":[a-zA-Z]+", ID)))
                        .andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
            }
        }
    }

    @Test
    void encaminhaRotasConhecidas() throws Exception {
        for (String rota : new String[]{"/", "/login", "/relatorios", "/empresas/" + ID + "/editar",
                "/lancamentos/" + ID + "/" + ID + "/estornar",
                "/estoque/produtos/" + ID}) {
            mvc.perform(get(rota)).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
        }
    }

    /**
     * Endereço inexistente ou removido (F2): sem fallback para a SPA (nada é encaminhado ao index.html) e sem
     * relaxar a autorização. Leituras fora da API recebem só a página estática 404 do SysFati, igual com ou sem
     * sessão; a API continua 401/403 em problem+json.
     */
    @Test
    void mantemAusenciaDeRecursosSemFallback() throws Exception {
        for (String rota : new String[]{"/desconhecida", "/estoque/produtos/invalido", "/patrimonio", "/depreciacao", "/error"}) {
            paginaInexistente(mvc.perform(get(rota)), rota);
            paginaInexistente(mvc.perform(get(rota).with(user("pessoa"))), rota);
        }
        mvc.perform(head("/patrimonio")).andExpect(status().isNotFound()).andExpect(forwardedUrl(null));
        for (String rota : new String[]{"/api", "/api/v1", "/api/v1/inexistente"}) {
            mvc.perform(get(rota)).andExpect(status().isUnauthorized()).andExpect(forwardedUrl(null))
                    .andExpect(content().string(""));
            mvc.perform(get(rota).with(user("pessoa"))).andExpect(status().isForbidden()).andExpect(forwardedUrl(null))
                    .andExpect(content().string(not(containsString("<html"))));
        }
        mvc.perform(get("/assets/ausente.js")).andExpect(status().isNotFound()).andExpect(forwardedUrl(null));
    }

    /** F3: o ícone da marca é estático público (como index e assets), referenciado pelo index e pela página 404. */
    @Test
    void publicaIconeDaMarca() throws Exception {
        var icone = java.nio.file.Path.of("frontend", "public", "favicon.svg");
        assertThat(java.nio.file.Files.readString(icone)).contains("#18181B", "#0D9488").doesNotContain("<script");
        assertThat(java.nio.file.Files.readString(java.nio.file.Path.of("frontend", "index.html")))
                .contains("href=\"/favicon.svg\"", "content=\"#18181B\"").doesNotContain("data:,");
        // Sem o build do frontend no classpath do teste, o recurso falta: deve dar 404 do recurso, não recusa de acesso.
        mvc.perform(get("/favicon.svg")).andExpect(status().isNotFound()).andExpect(forwardedUrl(null))
                .andExpect(content().string(not(containsString("Página indisponível"))));
        var pagina = new String(new org.springframework.core.io.ClassPathResource(SegurancaWeb.PAGINA_INEXISTENTE)
                .getContentAsByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(pagina).contains("href=\"/favicon.svg\"");
    }

    private static void paginaInexistente(ResultActions resultado, String rota) throws Exception {
        String corpo = resultado.andExpect(status().isNotFound()).andExpect(forwardedUrl(null))
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(corpo).as(rota).contains("Página indisponível", "Sys<span>Fati</span>", "href=\"/\"")
                .doesNotContain("<script", "LEX", rota);
    }

    @Test
    void preservaAutorizacaoDaApiEPdf() throws Exception {
        for (String rota : new String[]{"/api/v1/empresas",
                "/api/v1/empresas/" + ID + "/exercicios/" + ID + "/relatorios/diario/pdf"}) {
            mvc.perform(get(rota)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("AUTENTICACAO_NECESSARIA"))
                    .andExpect(forwardedUrl(null));
        }
    }

    @Test
    void preservaCsrfENegaEscritaNaSpa() throws Exception {
        mvc.perform(post("/api/v1/empresas")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACESSO_PROIBIDO"));
        for (var requisicao : new MockHttpServletRequestBuilder[]{
                post("/empresas"), patch("/empresas"), delete("/empresas")}) {
            mvc.perform(requisicao.with(csrf())).andExpect(status().isUnauthorized()).andExpect(forwardedUrl(null));
        }
    }

    @Test
    void usaEnderecoTcpParaLimitarCsrf() throws Exception {
        mvc.perform(get("/api/v1/auth/csrf").with(request -> {
                    request.setRemoteAddr("127.0.0.1");
                    return request;
                }).header("X-Forwarded-For", "192.0.2.1").header("X-Forwarded-Proto", "https")
                .header("Forwarded", "for=192.0.2.1;proto=https"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.token").isNotEmpty());
        verify(limite).contabilizar(LimiteAutenticacao.Rota.CSRF, "127.0.0.1");
    }

    @Test
    void carregaRestricoesDeProducao() {
        assertThat(ambiente.getProperty("server.address")).isEqualTo("127.0.0.1");
        assertThat(ambiente.getProperty("server.port")).isEqualTo("18080");
        assertThat(ambiente.getProperty("server.forward-headers-strategy")).isEqualTo("none");
        assertThat(ambiente.getProperty("server.servlet.session.cookie.secure")).isEqualTo("true");
        assertThat(ambiente.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
        assertThat(ambiente.getProperty("spring.flyway.enabled")).isEqualTo("true");
    }
}
