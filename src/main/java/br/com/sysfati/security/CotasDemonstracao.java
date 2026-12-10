package br.com.sysfati.security;

import br.com.sysfati.demo.ConfiguracaoDemonstracao;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

/**
 * Cotas por conta de demonstração (perfil {@code demo}), aplicadas depois da autenticação e do CSRF:
 * <ul>
 *     <li>conta expirada perde a sessão imediatamente, mesmo antes da limpeza;</li>
 *     <li>escritas por minuto, empresas, lançamentos, partidas, produtos e contas contábeis por conta;</li>
 *     <li>escritas recusadas quando o banco se aproxima do limite do plano gratuito.</li>
 * </ul>
 * As escritas de uma mesma conta são serializadas enquanto a cota é conferida e a operação executada, então duas
 * requisições simultâneas não ultrapassam o limite. Não substitui a autorização por empresa dos serviços.
 */
@Component
@Profile("demo")
class CotasDemonstracao {

    private static final String API = "/api/v1/empresas";
    private static final Pattern EMPRESAS = Pattern.compile("^/api/v1/empresas/?$");
    private static final Pattern PRODUTOS = Pattern.compile("^/api/v1/empresas/[^/]+/estoque/produtos/?$");
    private static final Pattern PLANO = Pattern.compile("^/api/v1/empresas/[^/]+/plano-contas/.*");
    private static final long CACHE_TAMANHO_NANOS = 60_000_000_000L;
    private static final int MAXIMO_EM_MEMORIA = 2000;

    private final ConfiguracaoDemonstracao config;
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final Map<UUID, ReentrantLock> travas = new ConcurrentHashMap<>();
    private final Map<UUID, ArrayDeque<Long>> escritas = new ConcurrentHashMap<>();
    private volatile long tamanhoBanco;
    private volatile long tamanhoLidoEm;

    CotasDemonstracao(ConfiguracaoDemonstracao config, JdbcTemplate jdbc, JsonMapper json) {
        this.config = config;
        this.jdbc = jdbc;
        this.json = json;
    }

    void filtrar(HttpServletRequest request, HttpServletResponse response, FilterChain cadeia)
            throws IOException, ServletException {
        PrincipalAutenticado principal = IdentidadeAutenticada.extrair(
                SecurityContextHolder.getContext().getAuthentication());
        if (principal == null) {
            cadeia.doFilter(request, response);
            return;
        }
        UUID usuarioId = principal.identidade().usuarioId();
        if (expirada(usuarioId)) {
            encerrarSessao(request);
            responder(response, 401, "AUTENTICACAO_NECESSARIA",
                    "A demonstração expirou. Inicie uma nova demonstração.");
            return;
        }
        String caminho = request.getRequestURI().substring(request.getContextPath().length());
        String metodo = request.getMethod();
        if (HttpMethod.GET.matches(metodo) || HttpMethod.HEAD.matches(metodo) || !caminho.startsWith(API)) {
            cadeia.doFilter(request, response);
            return;
        }
        ReentrantLock trava = travas.computeIfAbsent(usuarioId, id -> new ReentrantLock());
        trava.lock();
        try {
            String recusa = recusar(usuarioId, caminho, HttpMethod.POST.matches(metodo));
            if (recusa != null) {
                responder(response, 409, "LIMITE_DEMONSTRACAO", recusa);
                return;
            }
            cadeia.doFilter(request, response);
        } finally {
            trava.unlock();
        }
    }

    private boolean expirada(UUID usuarioId) {
        OffsetDateTime criado = jdbc.query("select criado_em from usuario where id = ?",
                resultado -> resultado.next() ? resultado.getObject(1, OffsetDateTime.class) : null, usuarioId);
        return criado == null || criado.toInstant().plusSeconds(config.validadeHoras() * 3600L).isBefore(Instant.now());
    }

    private String recusar(UUID usuarioId, String caminho, boolean inclusao) {
        if (!registrarEscrita(usuarioId)) {
            return "Limite de operações por minuto da demonstração atingido. Aguarde alguns instantes.";
        }
        if (bancoCheio()) {
            return "O armazenamento da demonstração está cheio no momento. Tente novamente mais tarde.";
        }
        if (!inclusao) {
            return null;
        }
        if (EMPRESAS.matcher(caminho).matches()) {
            return contar("select count(*) from empresa where usuario_id = ?", usuarioId) >= config.maxEmpresasPorConta()
                    ? "A demonstração permite até " + config.maxEmpresasPorConta() + " empresas por visitante." : null;
        }
        if (PRODUTOS.matcher(caminho).matches()) {
            return contar("""
                    select count(*) from produto_estoque p join empresa e on e.id = p.empresa_id where e.usuario_id = ?
                    """, usuarioId) >= config.maxProdutosPorConta()
                    ? "A demonstração permite até " + config.maxProdutosPorConta() + " produtos por visitante." : null;
        }
        if (PLANO.matcher(caminho).matches()) {
            return contar("""
                    select count(*) from conta_contabil c join plano_contas p on p.id = c.plano_contas_id
                    join empresa e on e.id = p.empresa_id where e.usuario_id = ?
                    """, usuarioId) >= config.maxContasContabeisPorConta()
                    ? "A demonstração atingiu o limite de contas contábeis por visitante." : null;
        }
        if (contar("""
                select count(*) from lancamento_contabil l join empresa e on e.id = l.empresa_id where e.usuario_id = ?
                """, usuarioId) >= config.maxLancamentosPorConta()) {
            return "A demonstração permite até " + config.maxLancamentosPorConta() + " lançamentos por visitante.";
        }
        if (contar("""
                select count(*) from partida_contabil p join lancamento_contabil l on l.id = p.lancamento_id
                join empresa e on e.id = l.empresa_id where e.usuario_id = ?
                """, usuarioId) >= config.maxPartidasPorConta()) {
            return "A demonstração atingiu o limite de partidas por visitante.";
        }
        return null;
    }

    private synchronized boolean registrarEscrita(UUID usuarioId) {
        long agora = System.nanoTime();
        if (escritas.size() > MAXIMO_EM_MEMORIA) {
            // Contas sem escrita no último minuto não precisam de estado; evita crescimento indefinido.
            escritas.entrySet().removeIf(entrada -> entrada.getValue().isEmpty()
                    || agora - entrada.getValue().peekLast() > 60_000_000_000L);        }
        ArrayDeque<Long> fila = escritas.computeIfAbsent(usuarioId, id -> new ArrayDeque<>());
        while (!fila.isEmpty() && agora - fila.peekFirst() > 60_000_000_000L) {
            fila.removeFirst();
        }
        if (fila.size() >= config.maxEscritasPorMinuto()) {
            return false;
        }
        fila.addLast(agora);
        return true;
    }

    private boolean bancoCheio() {
        long agora = System.nanoTime();
        if (tamanhoLidoEm == 0 || agora - tamanhoLidoEm > CACHE_TAMANHO_NANOS) {
            Long bytes = jdbc.queryForObject("select pg_database_size(current_database())", Long.class);
            tamanhoBanco = bytes == null ? 0 : bytes;
            tamanhoLidoEm = agora;
        }
        return tamanhoBanco >= config.limiteBancoMb() * 1024L * 1024L;
    }

    private long contar(String sql, UUID usuarioId) {
        Long total = jdbc.queryForObject(sql, Long.class, usuarioId);
        return total == null ? 0 : total;
    }

    private static void encerrarSessao(HttpServletRequest request) {
        HttpSession sessao = request.getSession(false);
        if (sessao != null) {
            try {
                sessao.invalidate();
            } catch (IllegalStateException ignorada) {
                // Já invalidada por uma requisição concorrente.
            }
        }
        SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
    }

    private void responder(HttpServletResponse response, int status, String codigo, String detalhe) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getOutputStream().write(json.writeValueAsBytes(Map.of("type", "about:blank", "status", status,
                "code", codigo, "detail", detalhe)));
    }
}
