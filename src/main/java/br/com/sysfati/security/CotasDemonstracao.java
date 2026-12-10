package br.com.sysfati.security;

import br.com.sysfati.demo.ConfiguracaoDemonstracao;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Cotas da demonstração (perfil {@code demo}): limites por visitante e expiração da conta temporária. */
@Component
@Profile("demo")
class CotasDemonstracao implements FiltroCotas {

    private final CotasUso cotas;

    CotasDemonstracao(ConfiguracaoDemonstracao config, JdbcTemplate jdbc, JsonMapper json) {
        var limites = new CotasUso.Limites("LIMITE_DEMONSTRACAO", "por visitante", config.maxEmpresasPorConta(),
                config.maxLancamentosPorConta(), config.maxPartidasPorConta(), config.maxProdutosPorConta(),
                config.maxContasContabeisPorConta(), config.maxEscritasPorMinuto(),
                config.limiteBancoMb() * 1024L * 1024L);
        this.cotas = new CotasUso(limites, usuarioId -> {
            OffsetDateTime criado = jdbc.query("select criado_em from usuario where id = ?",
                    resultado -> resultado.next() ? resultado.getObject(1, OffsetDateTime.class) : null, usuarioId);
            return criado == null
                    || criado.toInstant().plusSeconds(config.validadeHoras() * 3600L).isBefore(Instant.now());
        }, jdbc, json);
    }

    @Override
    public void filtrar(HttpServletRequest request, HttpServletResponse response, FilterChain cadeia)
            throws IOException, ServletException {
        cotas.filtrar(request, response, cadeia);
    }
}
