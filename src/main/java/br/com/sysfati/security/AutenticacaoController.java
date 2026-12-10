package br.com.sysfati.security;

import br.com.sysfati.security.AuditoriaAutenticacao.Acao;
import br.com.sysfati.security.Credenciais.DadosInvalidos;
import br.com.sysfati.security.IdentidadeAutenticada.Usuario;
import br.com.sysfati.security.UsuarioService.Cadastro;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.CookieClearingLogoutHandler;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(AutenticacaoController.BASE)
class AutenticacaoController {

    static final String BASE = "/api/v1/auth";

    private final UsuarioService usuarios;
    private final Credenciais credenciais;
    private final AuthenticationManager gerente;
    private final SessionAuthenticationStrategy sessao;
    private final HttpSessionSecurityContextRepository contexto;
    private final AuditoriaAutenticacao auditoria;
    private final SecurityContextLogoutHandler limparSessao;
    private final CookieClearingLogoutHandler limparCookie;
    private final LimiteAutenticacao limite;

    AutenticacaoController(UsuarioService usuarios, Credenciais credenciais, AuthenticationManager gerente,
                          SessionAuthenticationStrategy sessao, HttpSessionSecurityContextRepository contexto,
                          AuditoriaAutenticacao auditoria, SecurityContextLogoutHandler limparSessao,
                          CookieClearingLogoutHandler limparCookie, LimiteAutenticacao limite) {
        this.usuarios = usuarios;
        this.credenciais = credenciais;
        this.gerente = gerente;
        this.sessao = sessao;
        this.contexto = contexto;
        this.auditoria = auditoria;
        this.limparSessao = limparSessao;
        this.limparCookie = limparCookie;
        this.limite = limite;
    }

    @GetMapping("/csrf")
    Csrf obterCsrf(HttpServletRequest request) {
        var token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        return new Csrf(token.getToken(), token.getHeaderName());
    }

    @PostMapping(path = "/cadastro", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Usuario> cadastrar(@RequestBody Cadastro dados) {
        return ResponseEntity.status(HttpStatus.CREATED).body(usuarios.cadastrar(dados));
    }

    @PostMapping(path = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> entrar(@RequestBody Login dados, HttpServletRequest request, HttpServletResponse response) {
        String email;
        try {
            email = credenciais.normalizarEmail(dados.email());
        } catch (DadosInvalidos e) {
            return problema(HttpStatus.BAD_REQUEST, "LOGIN_INVALIDO", "Informe e-mail e senha válidos.");
        }
        if (!Credenciais.senhaUtilizavel(dados.senha())) {
            return problema(HttpStatus.BAD_REQUEST, "LOGIN_INVALIDO", "Informe e-mail e senha válidos.");
        }

        Authentication autenticacao = autenticar(email, dados.senha(), request.getRemoteAddr());

        Usuario usuario = IdentidadeAutenticada.extrair(autenticacao).identidade();
        sessao.onAuthentication(autenticacao, request, response);
        auditoria.registrar(Acao.LOGIN_SUCESSO, usuario.usuarioId());
        var novoContexto = SecurityContextHolder.createEmptyContext();
        novoContexto.setAuthentication(autenticacao);
        SecurityContextHolder.setContext(novoContexto);
        contexto.saveContext(novoContexto, request, response);
        return ResponseEntity.ok(usuario);
    }

    private Authentication autenticar(String email, String senha, String endereco) {
        try (var tentativa = limite.reservarLogin(email, endereco)) {
            try {
                Authentication autenticacao = gerente.authenticate(
                        UsernamePasswordAuthenticationToken.unauthenticated(email, senha));
                tentativa.sucesso();
                return autenticacao;
            } catch (BadCredentialsException e) {
                tentativa.falha();
                auditoria.registrar(Acao.LOGIN_REJEITADO, null);
                throw e;
            }
        }
    }

    @GetMapping("/me")
    Usuario consultar() {
        return IdentidadeAutenticada.atual();
    }

    @PostMapping(path = "/senha", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> alterarSenha(@RequestBody Senha dados, HttpServletRequest request, HttpServletResponse response) {
        usuarios.alterarSenha(dados.senhaAtual(), dados.novaSenha());
        Authentication autenticacao = SecurityContextHolder.getContext().getAuthentication();
        limparSessao.logout(request, response, autenticacao);
        limparCookie.logout(request, response, autenticacao);
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(LimiteAutenticacao.Excedido.class)
    ResponseEntity<Void> limiteExcedido(LimiteAutenticacao.Excedido erro) {
        return ResponseEntity.status(429).header(HttpHeaders.RETRY_AFTER, erro.retryAfter()).build();
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ProblemDetail> jsonInvalido() {
        return problema(HttpStatus.BAD_REQUEST, "JSON_INVALIDO", "Envie um JSON válido.");
    }

    @ExceptionHandler(DadosInvalidos.class)
    ResponseEntity<ProblemDetail> dadosInvalidos(DadosInvalidos erro) {
        return problema(HttpStatus.UNPROCESSABLE_CONTENT, "DADOS_INVALIDOS", erro.getMessage());
    }

    @ExceptionHandler(BadCredentialsException.class)
    ResponseEntity<ProblemDetail> credenciaisInvalidas() {
        return problema(HttpStatus.UNAUTHORIZED, "CREDENCIAIS_INVALIDAS", "Credenciais inválidas.");
    }

    @ExceptionHandler(UsuarioService.CadastroIndisponivel.class)
    ResponseEntity<ProblemDetail> cadastroIndisponivel() {
        return problema(HttpStatus.CONFLICT, "CADASTRO_INDISPONIVEL", "Não foi possível concluir o cadastro.");
    }

    @ExceptionHandler({DataAccessException.class, AuthenticationServiceException.class})
    ResponseEntity<ProblemDetail> bancoIndisponivel() {
        return problema(HttpStatus.SERVICE_UNAVAILABLE, "AUTENTICACAO_INDISPONIVEL",
                "O serviço de autenticação está indisponível.");
    }

    private static ResponseEntity<ProblemDetail> problema(HttpStatus status, String codigo, String detalhe) {
        var problema = ProblemDetail.forStatusAndDetail(status, detalhe);
        problema.setProperty("code", codigo);
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problema);
    }

    record Csrf(String token, String headerName) {}

    record Login(String email, @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String senha) {
        @Override
        public String toString() {
            return "Login";
        }
    }

    record Senha(@JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String senhaAtual,
                 @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String novaSenha) {
        @Override
        public String toString() {
            return "Senha";
        }
    }
}
