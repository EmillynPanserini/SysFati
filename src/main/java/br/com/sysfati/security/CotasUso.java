package br.com.sysfati.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Cotas de uso por usuário para hospedagem gratuita (perfis {@code demo} e {@code cloud}), aplicadas depois da
 * autenticação e do CSRF:
 * <ul>
 *     <li>conta expirada perde a sessão imediatamente (somente quando há regra de expiração);</li>
 *     <li>escritas por minuto, empresas, lançamentos, partidas, produtos e contas contábeis por usuário;</li>
 *     <li>escritas recusadas quando o banco se aproxima do limite do plano gratuito.</li>
 * </ul>
 * As escritas de um mesmo usuário são serializadas enquanto a cota é conferida e a operação executada, então
 * requisições simultâneas não ultrapassam o limite. Não substitui a autorização por empresa dos serviços.
 */
final class CotasUso {

    private static final String API = "/api/v1/empresas";
    private static final Pattern EMPRESAS = Pattern.compile("^/api/v1/empresas/?$");
    private static final Pattern PRODUTOS = Pattern.compile("^/api/v1/empresas/[^/]+/estoque/produtos/?$");
    private static final Pattern PLANO = Pattern.compile("^/api/v1/empresas/[^/]+/plano-contas/.*");
    private static final long CACHE_TAMANHO_NANOS = 60_000_000_000L;
    private static final int MAXIMO_EM_MEMORIA = 2000;

    /** Limites por usuário; {@code rotulo} completa as mensagens (ex.: "por visitante", "por usuário"). */
    record Limites(String codigo, String rotulo, int empresas, int lancamentos, int partidas, int produtos,
                   int contasContabeis, int escritasPorMinuto, long limiteBancoBytes) {}

    private final Limites config;
    private final Predicate<UUID> expirada;
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final Map<UUID, ReentrantLock> travas = new ConcurrentHashMap<>();
    private final Map<UUID, ArrayDeque<Long>> escritas = new ConcurrentHashMap<>();
    private volatile long tamanhoBanco;
    private volatile long tamanhoLidoEm;

    CotasUso(Limites config, Predicate<UUID> expirada, JdbcTemplate jdbc, JsonMapper json) {
        this.config = config;
        this.expirada = expirada;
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
        if (expirada != null && expirada.test(usuarioId)) {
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
                responder(response, 409, config.codigo(), recusa);
                return;
            }
            cadeia.doFilter(request, response);
        } finally {
            trava.unlock();
        }
    }

    private String recusar(UUID usuarioId, String caminho, boolean inclusao) {
        if (!registrarEscrita(usuarioId)) {
            return "Limite de operações por minuto atingido. Aguarde alguns instantes.";
        }
        if (bancoCheio()) {
            return "O armazenamento gratuito do sistema está cheio no momento. Não é possível gravar novos dados.";
        }
        if (!inclusao) {
            return null;
        }
        if (EMPRESAS.matcher(caminho).matches()) {
            return contar("select count(*) from empresa where usuario_id = ?", usuarioId) >= config.empresas()
                    ? "O limite é de " + config.empresas() + " empresas " + config.rotulo() + "." : null;
        }
        if (PRODUTOS.matcher(caminho).matches()) {
            return contar("""
                    select count(*) from produto_estoque p join empresa e on e.id = p.empresa_id where e.usuario_id = ?
                    """, usuarioId) >= config.produtos()
                    ? "O limite é de " + config.produtos() + " produtos " + config.rotulo() + "." : null;
        }
        if (PLANO.matcher(caminho).matches()) {
            return contar("""
                    select count(*) from conta_contabil c join plano_contas p on p.id = c.plano_contas_id
                    join empresa e on e.id = p.empresa_id where e.usuario_id = ?
                    """, usuarioId) >= config.contasContabeis()
                    ? "O limite de contas contábeis " + config.rotulo() + " foi atingido." : null;
        }
        if (contar("""
                select count(*) from lancamento_contabil l join empresa e on e.id = l.empresa_id where e.usuario_id = ?
                """, usuarioId) >= config.lancamentos()) {
            return "O limite é de " + config.lancamentos() + " lançamentos " + config.rotulo() + ".";
        }
        if (contar("""
                select count(*) from partida_contabil p join lancamento_contabil l on l.id = p.lancamento_id
                join empresa e on e.id = l.empresa_id where e.usuario_id = ?
                """, usuarioId) >= config.partidas()) {
            return "O limite de partidas " + config.rotulo() + " foi atingido.";
        }
        return null;
    }

    private synchronized boolean registrarEscrita(UUID usuarioId) {
        long agora = System.nanoTime();
        if (escritas.size() > MAXIMO_EM_MEMORIA) {
            // Contas sem escrita no último minuto não precisam de estado; evita crescimento indefinido.
            escritas.entrySet().removeIf(entrada -> entrada.getValue().isEmpty()
                    || agora - entrada.getValue().peekLast() > 60_000_000_000L);
        }
        ArrayDeque<Long> fila = escritas.computeIfAbsent(usuarioId, id -> new ArrayDeque<>());
        while (!fila.isEmpty() && agora - fila.peekFirst() > 60_000_000_000L) {
            fila.removeFirst();
        }
        if (fila.size() >= config.escritasPorMinuto()) {
            return false;
        }
        fila.addLast(agora);
        return true;
    }

    boolean bancoCheio() {
        long agora = System.nanoTime();
        if (tamanhoLidoEm == 0 || agora - tamanhoLidoEm > CACHE_TAMANHO_NANOS) {
            Long bytes = jdbc.queryForObject("select pg_database_size(current_database())", Long.class);
            tamanhoBanco = bytes == null ? 0 : bytes;
            tamanhoLidoEm = agora;
        }
        return tamanhoBanco >= config.limiteBancoBytes();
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

    void responder(HttpServletResponse response, int status, String codigo, String detalhe) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getOutputStream().write(json.writeValueAsBytes(Map.of("type", "about:blank", "status", status,
                "code", codigo, "detail", detalhe)));
    }
}
