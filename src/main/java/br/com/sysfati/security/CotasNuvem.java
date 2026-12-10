package br.com.sysfati.security;

import br.com.sysfati.hospedagem.ConfiguracaoNuvem;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.ArrayDeque;

import static br.com.sysfati.security.AutenticacaoController.BASE;

/**
 * Cotas da versão completa hospedada (perfil {@code cloud}).
 * <ul>
 *     <li>Cadastro público: teto global de novos cadastros por hora e de usuários no total, além do limite por
 *     endereço já aplicado na entrada. Os cadastros são serializados, então os tetos são exatos nesta instância.</li>
 *     <li>Uso: as mesmas cotas por usuário da {@link CotasUso}, sem expiração de conta.</li>
 * </ul>
 */
@Component
@Profile("cloud")
class CotasNuvem implements FiltroCotas {

    private static final String CADASTRO = BASE + "/cadastro";
    private static final long HORA_NANOS = 3_600_000_000_000L;

    private final ConfiguracaoNuvem config;
    private final JdbcTemplate jdbc;
    private final CotasUso cotas;
    private final ArrayDeque<Long> cadastros = new ArrayDeque<>();

    CotasNuvem(ConfiguracaoNuvem config, JdbcTemplate jdbc, JsonMapper json) {
        this.config = config;
        this.jdbc = jdbc;
        this.cotas = new CotasUso(new CotasUso.Limites("LIMITE_USO", "por usuário",
                config.maxEmpresasPorUsuario(), config.maxLancamentosPorUsuario(), config.maxPartidasPorUsuario(),
                config.maxProdutosPorUsuario(), config.maxContasContabeisPorUsuario(), config.maxEscritasPorMinuto(),
                config.limiteBancoMb() * 1024L * 1024L), null, jdbc, json);
    }

    @Override
    public void filtrar(HttpServletRequest request, HttpServletResponse response, FilterChain cadeia)
            throws IOException, ServletException {
        String caminho = request.getRequestURI().substring(request.getContextPath().length());
        if (HttpMethod.POST.matches(request.getMethod()) && CADASTRO.equals(caminho)) {
            cadastrar(request, response, cadeia);
        } else {
            cotas.filtrar(request, response, cadeia);
        }
    }

    private synchronized void cadastrar(HttpServletRequest request, HttpServletResponse response, FilterChain cadeia)
            throws IOException, ServletException {
        long agora = System.nanoTime();
        while (!cadastros.isEmpty() && agora - cadastros.peekFirst() > HORA_NANOS) {
            cadastros.removeFirst();
        }
        Long usuarios = jdbc.queryForObject("select count(*) from usuario", Long.class);
        if (cadastros.size() >= config.maxCadastrosPorHora()
                || (usuarios != null && usuarios >= config.maxUsuarios())
                || cotas.bancoCheio()) {
            response.setHeader("Retry-After", "3600");
            cotas.responder(response, HttpStatus.TOO_MANY_REQUESTS.value(), "CADASTROS_ESGOTADOS",
                    "Novos cadastros estão temporariamente indisponíveis. Tente novamente mais tarde.");
            return;
        }
        cadeia.doFilter(request, response);
        if (response.getStatus() == HttpStatus.CREATED.value()) {
            cadastros.addLast(agora);
        }
    }
}
