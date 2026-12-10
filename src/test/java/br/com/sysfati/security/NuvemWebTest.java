package br.com.sysfati.security;

import br.com.sysfati.demo.ConfiguracaoDemonstracao;
import br.com.sysfati.demo.DadosFicticios;
import br.com.sysfati.demo.LimpezaDemonstracao;
import br.com.sysfati.demo.ModuloDemonstracao;
import br.com.sysfati.hospedagem.ModuloNuvem;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static br.com.sysfati.security.AutenticacaoController.BASE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Perfil {@code cloud} (versão completa hospedada) sobre o banco de teste isolado: cadastro normal com teto global,
 * nada da demonstração carregado, dados permanentes, isolamento entre usuários e cotas sob concorrência.
 */
@ActiveProfiles({"test", "cloud"})
@SpringBootTest(properties = {
        "sysfati.autenticacao.cadastros-por-minuto=1000",
        "sysfati.autenticacao.logins-por-minuto=1000",
        "sysfati.autenticacao.posts-por-minuto=10000",
        "sysfati.cloud.max-cadastros-por-hora=3",
        "sysfati.cloud.max-usuarios=100000",
        "sysfati.cloud.max-empresas-por-usuario=3"})
@AutoConfigureMockMvc
class NuvemWebTest {

    private static final String API = "/api/v1";
    private static final String SENHA = "senha-de-teste-bem-longa";

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JsonMapper json;
    @Autowired private ApplicationContext contexto;
    @Autowired private UsuarioService usuarios;

    @Test
    void nadaDaDemonstracaoECarregadoENenhumaLimpezaEAgendada() throws Exception {
        for (Class<?> tipo : List.of(ModuloDemonstracao.class, ConfiguracaoDemonstracao.class, DadosFicticios.class,
                LimpezaDemonstracao.class, AcessoDemonstracao.class, CotasDemonstracao.class)) {
            assertThat(contexto.getBeanNamesForType(tipo)).as(tipo.getSimpleName()).isEmpty();
        }
        assertThat(contexto.getBeansOfType(ScheduledTaskHolder.class).values())
                .allSatisfy(agenda -> assertThat(agenda.getScheduledTasks()).isEmpty());
        assertThat(contexto.getBeanNamesForType(CotasNuvem.class)).hasSize(1);
        for (var requisicao : List.of(get(BASE + "/demo"), post(BASE + "/demo").with(csrf()))) {
            assertThat(mvc.perform(requisicao).andReturn().getResponse().getStatus()).isIn(401, 403);
        }
        String saude = mvc.perform(get(API + "/saude")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(saude).propertyNames()).containsExactly("status");
    }

    @Test
    void perfisCloudEDemoJuntosSaoRecusados() {
        var ambiente = new MockEnvironment();
        ambiente.setActiveProfiles("prod", "cloud", "demo");
        assertThatThrownBy(() -> new ModuloNuvem(ambiente)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void cadastroPublicoNormalComTetoGlobalExatoSobConcorrencia() throws Exception {
        String lote = UUID.randomUUID().toString().substring(0, 8);
        List<Callable<Integer>> tarefas = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            String email = "nuvem-" + lote + "-" + i + "@example.test";
            String endereco = "203.0.113." + (10 + i);
            tarefas.add(() -> mvc.perform(post(BASE + "/cadastro").with(csrf()).with(endereco(endereco))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"nome\":\"Pessoa\",\"email\":\"" + email + "\",\"senha\":\"" + SENHA + "\"}"))
                    .andReturn().getResponse().getStatus());
        }
        List<Integer> status = executar(tarefas);
        assertThat(Collections.frequency(status, 201)).isEqualTo(3);
        assertThat(Collections.frequency(status, 429)).isEqualTo(5);
        assertThat(jdbc.queryForObject("select count(*) from usuario where email like ?", Integer.class,
                "nuvem-" + lote + "-%")).isEqualTo(3);
        mvc.perform(post(BASE + "/cadastro").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nome\":\"P\",\"email\":\"outro-" + lote + "@example.test\",\"senha\":\"" + SENHA + "\"}"))
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("CADASTROS_ESGOTADOS"));
    }

    @Test
    void usuariosIsoladosDadosPermanentesECotaDeEmpresasSobConcorrencia() throws Exception {
        MockHttpSession a = entrar(novoUsuario());
        MockHttpSession b = entrar(novoUsuario());
        String empresaB = criarEmpresa(b);

        JsonNode listaA = json.readTree(mvc.perform(get(API + "/empresas").session(a)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(listaA.get("itens").size()).isZero();
        assertThat(mvc.perform(get(API + "/empresas/" + empresaB).session(a)).andReturn().getResponse().getStatus())
                .isIn(403, 404);
        assertThat(mvc.perform(post(API + "/empresas/" + empresaB + "/arquivamento").session(a).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"motivo\":\"x\"}")).andReturn().getResponse()
                .getStatus()).isIn(403, 404);

        // Sem limpeza: uma conta antiga continua com acesso e com os dados.
        UUID usuarioB = jdbc.queryForObject("select usuario_id from empresa where id = ?::uuid", UUID.class, empresaB);
        jdbc.update("update usuario set criado_em = now() - interval '400 days' where id = ?", usuarioB);
        mvc.perform(get(API + "/empresas/" + empresaB).session(b)).andExpect(status().isOk());

        List<Callable<Integer>> tarefas = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            tarefas.add(() -> mvc.perform(post(API + "/empresas").session(a).with(csrf())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"razaoSocial\":\"Empresa\",\"inicioEscrituracao\":\"" + YearMonth.now() + "\"}"))
                    .andReturn().getResponse().getStatus());
        }
        List<Integer> status = executar(tarefas);
        assertThat(Collections.frequency(status, 201)).isEqualTo(3);
        assertThat(Collections.frequency(status, 409)).isEqualTo(9);
        String usuarioA = json.readTree(mvc.perform(get(BASE + "/me").session(a)).andReturn().getResponse()
                .getContentAsString()).get("usuarioId").asString();
        assertThat(jdbc.queryForObject("select count(*) from empresa where usuario_id = ?::uuid", Integer.class,
                usuarioA)).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from empresa where usuario_id = ?", Integer.class, usuarioB))
                .isEqualTo(1);
    }

    private String novoUsuario() {
        String email = "nuvem-" + UUID.randomUUID() + "@example.test";
        usuarios.cadastrar(new UsuarioService.Cadastro("Pessoa de Teste", email, SENHA));
        return email;
    }

    private MockHttpSession entrar(String email) throws Exception {
        return (MockHttpSession) mvc.perform(post(BASE + "/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"senha\":\"" + SENHA + "\"}"))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }

    private String criarEmpresa(MockHttpSession sessao) throws Exception {
        String corpo = mvc.perform(post(API + "/empresas").session(sessao).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"razaoSocial\":\"Empresa B\",\"inicioEscrituracao\":\"" + YearMonth.now() + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(corpo).get("id").asString();
    }

    private static List<Integer> executar(List<Callable<Integer>> tarefas) throws Exception {
        try (var executor = Executors.newFixedThreadPool(tarefas.size())) {
            List<Integer> resultados = new ArrayList<>();
            for (Future<Integer> futuro : executor.invokeAll(tarefas)) {
                resultados.add(futuro.get());
            }
            return resultados;
        }
    }

    private static RequestPostProcessor endereco(String endereco) {
        return requisicao -> {
            requisicao.setRemoteAddr(endereco);
            return requisicao;
        };
    }
}
