package br.com.sysfati.security;

import br.com.sysfati.demo.ConfiguracaoDemonstracao;
import br.com.sysfati.demo.DadosFicticios;
import br.com.sysfati.demo.LimpezaDemonstracao;
import br.com.sysfati.demo.ModuloDemonstracao;
import br.com.sysfati.hospedagem.SaudeHospedagem;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static br.com.sysfati.security.AutenticacaoController.BASE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Sem o perfil {@code demo}, nenhum componente, rota ou cota da demonstração existe. */
@ActiveProfiles("test")
@SpringBootTest
@AutoConfigureMockMvc
class DemonstracaoAusenteWebTest {

    @Autowired private ApplicationContext contexto;
    @Autowired private MockMvc mvc;

    @Test
    void nenhumComponenteDeDemonstracaoECarregado() {
        for (Class<?> tipo : List.of(ModuloDemonstracao.class, ConfiguracaoDemonstracao.class, DadosFicticios.class,
                LimpezaDemonstracao.class, SaudeHospedagem.class, AcessoDemonstracao.class,
                CotasDemonstracao.class)) {
            assertThat(contexto.getBeanNamesForType(tipo)).as(tipo.getSimpleName()).isEmpty();
        }
    }

    @Test
    void rotasDeDemonstracaoSaoRecusadas() throws Exception {
        for (var requisicao : List.of(get(BASE + "/demo"), post(BASE + "/demo").with(csrf()), get("/api/v1/saude"))) {
            int status = mvc.perform(requisicao).andReturn().getResponse().getStatus();
            assertThat(status).isIn(401, 403);
        }
    }
}
