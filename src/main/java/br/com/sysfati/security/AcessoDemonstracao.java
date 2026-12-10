package br.com.sysfati.security;

import br.com.sysfati.demo.ConfiguracaoDemonstracao;
import br.com.sysfati.demo.DadosFicticios;
import br.com.sysfati.security.AuditoriaAutenticacao.Acao;
import br.com.sysfati.security.IdentidadeAutenticada.Usuario;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Acesso de demonstração (perfil {@code demo}): cada visitante recebe uma conta temporária comum, sem nenhum
 * privilégio especial, com uma empresa fictícia já escriturada. A senha é aleatória e descartada: só a sessão
 * criada aqui dá acesso à conta, que expira após {@code validadeHoras}. O isolamento entre visitantes é o mesmo
 * das contas normais (autorização por titular da empresa nos serviços).
 * <p>
 * Proteção contra criação excessiva: limite por endereço (por minuto, no filtro de entrada, e por hora, aqui),
 * limite global por hora, teto de contas ativas e teto de ocupação do banco. A criação é serializada, então os
 * tetos são exatos nesta instância única.
 */
@RestController
@Profile("demo")
@RequestMapping(AutenticacaoController.BASE + "/demo")
class AcessoDemonstracao {

    record Informacoes(boolean ativo, int validadeHoras, String desenvolvedora, String github) {}

    static final class Indisponivel extends RuntimeException {
        private final String codigo;

        Indisponivel(String codigo, String mensagem) {
            super(mensagem);
            this.codigo = codigo;
        }
    }

    private static final SecureRandom ALEATORIO = new SecureRandom();

    private final ConfiguracaoDemonstracao config;
    private final UsuarioService usuarios;
    private final DadosFicticios dados;
    private final AuthenticationManager gerente;
    private final SessionAuthenticationStrategy sessao;
    private final HttpSessionSecurityContextRepository contexto;
    private final AuditoriaAutenticacao auditoria;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transacao;
    private final Clock relogio;
    private final Map<String, ArrayDeque<Instant>> porEndereco = new HashMap<>();

    AcessoDemonstracao(ConfiguracaoDemonstracao config, UsuarioService usuarios, DadosFicticios dados,
                       AuthenticationManager gerente, SessionAuthenticationStrategy sessao,
                       HttpSessionSecurityContextRepository contexto, AuditoriaAutenticacao auditoria,
                       JdbcTemplate jdbc, PlatformTransactionManager transacoes) {
        this.config = config;
        this.usuarios = usuarios;
        this.dados = dados;
        this.gerente = gerente;
        this.sessao = sessao;
        this.contexto = contexto;
        this.auditoria = auditoria;
        this.jdbc = jdbc;
        this.transacao = new TransactionTemplate(transacoes);
        transacao.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.relogio = Clock.systemDefaultZone();
    }

    @GetMapping
    Informacoes informar() {
        return new Informacoes(true, config.validadeHoras(), config.desenvolvedora(), config.github());
    }

    @PostMapping
    ResponseEntity<Usuario> iniciar(HttpServletRequest request, HttpServletResponse response) {
        String senha = senhaAleatoria();
        Usuario usuario = criar(request.getRemoteAddr(), senha);
        Authentication autenticacao = gerente.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(usuario.email(), senha));
        sessao.onAuthentication(autenticacao, request, response);
        auditoria.registrar(Acao.LOGIN_SUCESSO, usuario.usuarioId());
        var novoContexto = SecurityContextHolder.createEmptyContext();
        novoContexto.setAuthentication(autenticacao);
        SecurityContextHolder.setContext(novoContexto);
        contexto.saveContext(novoContexto, request, response);
        return ResponseEntity.status(HttpStatus.CREATED).body(usuario);
    }

    private synchronized Usuario criar(String endereco, String senha) {
        Instant agora = relogio.instant();
        reservarEndereco(endereco, agora);
        return transacao.execute(status -> {
            verificarTetos();
            UUID id = UUID.randomUUID();
            String email = ConfiguracaoDemonstracao.PREFIXO_EMAIL + id + ConfiguracaoDemonstracao.DOMINIO_EMAIL;
            Usuario usuario = usuarios.cadastrar(new UsuarioService.Cadastro("Visitante da demonstração", email, senha));
            dados.preparar(usuario.usuarioId(), LocalDate.now(relogio));
            return usuario;
        });
    }

    private void reservarEndereco(String endereco, Instant agora) {
        Instant limite = agora.minus(Duration.ofHours(1));
        porEndereco.values().forEach(fila -> {
            while (!fila.isEmpty() && fila.peekFirst().isBefore(limite)) {
                fila.removeFirst();
            }
        });
        porEndereco.values().removeIf(ArrayDeque::isEmpty);
        ArrayDeque<Instant> fila = porEndereco.computeIfAbsent(endereco, chave -> new ArrayDeque<>());
        if (fila.size() >= config.maxContasPorEnderecoPorHora()) {
            throw new Indisponivel("LIMITE_DEMONSTRACAO",
                    "Limite de demonstrações por hora atingido neste endereço. Tente novamente mais tarde.");
        }
        fila.addLast(agora);
    }

    private void verificarTetos() {
        String prefixo = ConfiguracaoDemonstracao.PREFIXO_EMAIL + "%";
        String dominio = "%" + ConfiguracaoDemonstracao.DOMINIO_EMAIL;
        Integer ativas = jdbc.queryForObject("""
                select count(*) from usuario where email like ? and email like ?
                and criado_em >= now() - make_interval(hours => ?)
                """, Integer.class, prefixo, dominio, config.validadeHoras());
        Integer ultimaHora = jdbc.queryForObject("""
                select count(*) from usuario where email like ? and email like ? and criado_em >= now() - interval '1 hour'
                """, Integer.class, prefixo, dominio);
        Long bytes = jdbc.queryForObject("select pg_database_size(current_database())", Long.class);
        if ((ativas != null && ativas >= config.maxContasAtivas())
                || (ultimaHora != null && ultimaHora >= config.maxContasPorHora())
                || (bytes != null && bytes >= config.limiteBancoMb() * 1024L * 1024L)) {
            throw new Indisponivel("DEMONSTRACAO_LOTADA",
                    "A demonstração atingiu o limite de visitantes no momento. Tente novamente mais tarde.");
        }
    }

    private static String senhaAleatoria() {
        byte[] bytes = new byte[32];
        ALEATORIO.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    @ExceptionHandler(Indisponivel.class)
    ResponseEntity<ProblemDetail> indisponivel(Indisponivel erro) {
        var problema = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, erro.getMessage());
        problema.setProperty("code", erro.codigo);
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).header(HttpHeaders.RETRY_AFTER, "600")
                .contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problema);
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<ProblemDetail> bancoIndisponivel() {
        var problema = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "A demonstração está indisponível no momento. Tente novamente em instantes.");
        problema.setProperty("code", "DEMONSTRACAO_INDISPONIVEL");
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problema);
    }
}
