package br.com.sysfati.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.YearMonth;
import java.util.UUID;

import static br.com.sysfati.security.AutenticacaoController.BASE;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Perfil {@code cloud} com o banco acima do limite configurado: cadastros e escritas param, consultas continuam. */
@ActiveProfiles({"test", "cloud"})
@SpringBootTest(properties = "sysfati.cloud.limite-banco-mb=1")
@AutoConfigureMockMvc
class NuvemArmazenamentoWebTest {

    private static final String SENHA = "senha-de-teste-bem-longa";

    @Autowired private MockMvc mvc;
    @Autowired private UsuarioService usuarios;

    @Test
    void bancoCheioRecusaCadastroEEscritaMasPreservaConsulta() throws Exception {
        mvc.perform(post(BASE + "/cadastro").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nome\":\"P\",\"email\":\"cheio-" + UUID.randomUUID() + "@example.test\",\"senha\":\"" + SENHA + "\"}"))
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("CADASTROS_ESGOTADOS"));

        String email = "cheio-" + UUID.randomUUID() + "@example.test";
        usuarios.cadastrar(new UsuarioService.Cadastro("Pessoa", email, SENHA));
        var sessao = (MockHttpSession) mvc.perform(post(BASE + "/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"senha\":\"" + SENHA + "\"}"))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
        mvc.perform(post("/api/v1/empresas").session(sessao).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"razaoSocial\":\"Empresa\",\"inicioEscrituracao\":\"" + YearMonth.now() + "\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LIMITE_USO"));
        mvc.perform(get("/api/v1/empresas").session(sessao)).andExpect(status().isOk());
        mvc.perform(get(BASE + "/me").session(sessao)).andExpect(status().isOk());
    }
}
