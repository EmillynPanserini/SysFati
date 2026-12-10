package br.com.sysfati.security;

import br.com.sysfati.api.ApiContabil;
import br.com.sysfati.hospedagem.SaudeHospedagem;
import br.com.sysfati.domain.contabil.entity.Usuario;
import br.com.sysfati.domain.contabil.repository.UsuarioRepository;
import br.com.sysfati.security.AuditoriaAutenticacao.Acao;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.ServletException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.authentication.logout.CookieClearingLogoutHandler;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

import static br.com.sysfati.security.AutenticacaoController.BASE;

/**
 * Segurança web: sessão HTTP com cookie próprio ({@code SYSFATISESSION}), troca do identificador de sessão no
 * login (anti fixação) e token CSRF guardado na sessão, renovado após autenticação; o frontend o devolve em
 * cabeçalho nas operações de escrita. Autorização por empresa não está aqui: é feita nos serviços
 * ({@code ConsultaContabil}). Credenciais de banco e limites vêm de variáveis de ambiente/propriedades, nunca
 * do código; erros são traduzidos sem expor detalhes internos.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@EnableConfigurationProperties(ConfiguracaoLimitesAutenticacao.class)
class SegurancaWeb {

    static final String PAGINA_INEXISTENTE = "sysfati/pagina-inexistente.html";

    @Bean
    LongSupplier relogioAutenticacao() {
        return System::nanoTime;
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return Credenciais.encoder();
    }

    @Bean
    AuthenticationManager authenticationManager(UsuarioRepository usuarios, PasswordEncoder encoder) {
        var provedor = new DaoAuthenticationProvider(email -> usuarios.buscarPorEmailNormalizado(email)
                .filter(Usuario::isAtivo)
                .filter(usuario -> Credenciais.formatoSuportado(usuario.getSenhaHash()))
                .map(PrincipalAutenticado::new)
                .orElseThrow(() -> new UsernameNotFoundException("Credenciais inválidas.")));
        provedor.setPasswordEncoder(encoder);
        return new ProviderManager(provedor);
    }

    @Bean
    HttpSessionSecurityContextRepository repositorioContexto() {
        var contexto = new HttpSessionSecurityContextRepository();
        contexto.setDisableUrlRewriting(true);
        return contexto;
    }

    @Bean
    HttpSessionCsrfTokenRepository repositorioCsrf() {
        return new HttpSessionCsrfTokenRepository();
    }

    @Bean
    SessionAuthenticationStrategy estrategiaSessao(HttpSessionCsrfTokenRepository csrf) {
        return new CompositeSessionAuthenticationStrategy(List.of(
                new ChangeSessionIdAuthenticationStrategy(), new CsrfAuthenticationStrategy(csrf)));
    }

    @Bean
    CookieClearingLogoutHandler removerCookie(@Value("${server.servlet.session.cookie.name}") String nomeCookie) {
        return new CookieClearingLogoutHandler(nomeCookie);
    }

    @Bean
    SecurityContextLogoutHandler limparSessao(HttpSessionSecurityContextRepository contexto) {
        var logout = new SecurityContextLogoutHandler();
        logout.setSecurityContextRepository(contexto);
        return logout;
    }

    @Bean
    SecurityFilterChain seguranca(HttpSecurity http, HttpSessionSecurityContextRepository contexto,
                                  HttpSessionCsrfTokenRepository csrf, CookieClearingLogoutHandler cookie,
                                  UsuarioRepository usuarios, AuditoriaAutenticacao auditoria,
                                  LimiteAutenticacao limite, ConfiguracaoLimitesAutenticacao configLimites,
                                  JsonMapper json, ObjectProvider<DistribuicaoSpa> spa,
                                  ObjectProvider<FiltroCotas> cotas, ObjectProvider<SaudeHospedagem> saude,
                                  ObjectProvider<AcessoDemonstracao> demonstracao) throws Exception {
        var rotasApi = ApiContabil.rotas();
        var distribuicaoSpa = spa.getIfAvailable();
        // Somente nos perfis de hospedagem ("cloud" ou "demo"): fora deles os beans não existem e nada muda.
        var cotasHospedagem = cotas.getIfAvailable();
        boolean saudeHospedagem = saude.getIfAvailable() != null;
        boolean acessoDemonstracao = demonstracao.getIfAvailable() != null;
        RequestMatcher recursosPublicos = distribuicaoSpa == null
                ? request -> false : distribuicaoSpa.recursosPublicos();
        var logoutPost = PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, BASE + "/logout");
        byte[] paginaInexistente = new ClassPathResource(PAGINA_INEXISTENTE).getContentAsByteArray();
        return http
                .csrf(config -> config.csrfTokenRepository(csrf))
                .securityContext(config -> config.securityContextRepository(contexto).requireExplicitSave(true))
                .requestCache(AbstractHttpConfigurer::disable)
                .exceptionHandling(config -> config
                        .authenticationEntryPoint((req, res, ex) -> {
                            if (navegacaoInexistente(req)) {
                                escreverPaginaInexistente(res, paginaInexistente);
                                return;
                            }
                            res.setStatus(401);
                            if (rotasApi.matches(req)) {
                                escreverProblema(res, json, "AUTENTICACAO_NECESSARIA", "Entre na sua conta para continuar.");
                            }
                        })
                        .accessDeniedHandler((req, res, ex) -> {
                            if (navegacaoInexistente(req)) {
                                escreverPaginaInexistente(res, paginaInexistente);
                                return;
                            }
                            res.setStatus(403);
                            if (rotasApi.matches(req)) {
                                escreverProblema(res, json, "ACESSO_PROIBIDO", "Acesso proibido. Verifique a sessão e o token CSRF.");
                            }
                        }))
                .authorizeHttpRequests(acesso -> {
                    if (acessoDemonstracao) {
                        // Demonstração: contas só pelo acesso temporário; o cadastro manual fica fechado.
                        acesso.requestMatchers(HttpMethod.POST, BASE + "/cadastro").denyAll()
                                .requestMatchers(HttpMethod.GET, BASE + "/demo").permitAll()
                                .requestMatchers(HttpMethod.POST, BASE + "/demo").permitAll();
                    }
                    if (saudeHospedagem) {
                        acesso.requestMatchers(HttpMethod.GET, SaudeHospedagem.CAMINHO).permitAll();
                    }
                    acesso
                        .requestMatchers(HttpMethod.GET, BASE + "/csrf").permitAll()
                        .requestMatchers(HttpMethod.POST, BASE + "/cadastro", BASE + "/login").permitAll()
                        .requestMatchers(HttpMethod.GET, BASE + "/me").authenticated()
                        .requestMatchers(HttpMethod.POST, BASE + "/logout", BASE + "/senha").authenticated()
                        .requestMatchers(rotasApi).authenticated()
                        .requestMatchers(recursosPublicos).permitAll()
                        .anyRequest().denyAll();
                })
                .logout(config -> config
                        .logoutRequestMatcher(request -> logoutPost.matches(request)
                                && IdentidadeAutenticada.extrair(SecurityContextHolder.getContext()
                                .getAuthentication()) != null)
                        .addLogoutHandler(cookie)
                        .logoutSuccessHandler((req, res, autenticacao) -> {
                            PrincipalAutenticado principal = IdentidadeAutenticada.extrair(autenticacao);
                            auditoria.registrar(Acao.LOGOUT, principal.identidade().usuarioId());
                            res.setStatus(204);
                        }))
                .addFilterAfter(new RevalidarSessao(usuarios), SecurityContextHolderFilter.class)
                .addFilterBefore(FiltrosAutenticacao.protegerEntrada(limite, configLimites.corpoMaximoBytes()), CsrfFilter.class)
                .addFilterAfter(FiltrosAutenticacao.contabilizarAposCsrf(limite), CsrfFilter.class)
                .addFilterAfter(new OncePerRequestFilter() {
                    @Override
                    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                                    FilterChain cadeia) throws ServletException, IOException {
                        if (cotasHospedagem == null) {
                            cadeia.doFilter(request, response);
                        } else {
                            cotasHospedagem.filtrar(request, response, cadeia);
                        }
                    }
                }, CsrfFilter.class)
                .build();
    }

    /**
     * Leitura de endereço fora da API que a autorização recusou (rota inexistente ou removida, digitada na barra).
     * A decisão de acesso não muda: a recusa continua, só a resposta deixa de ser a página de erro do navegador.
     * A página é estática, sem dados nem scripts, e é a mesma com ou sem sessão (não revela o estado da sessão).
     * Escritas e a API mantêm 401/403 com {@code problem+json}.
     */
    static boolean navegacaoInexistente(HttpServletRequest request) {
        String metodo = request.getMethod();
        if (request.getDispatcherType() != DispatcherType.REQUEST
                || !(HttpMethod.GET.matches(metodo) || HttpMethod.HEAD.matches(metodo))) {
            return false;
        }
        String caminho = request.getRequestURI().substring(request.getContextPath().length());
        return !(caminho.equals("/api") || caminho.startsWith("/api/"));
    }

    private static void escreverPaginaInexistente(HttpServletResponse resposta, byte[] pagina) throws IOException {
        resposta.setStatus(404);
        resposta.setContentType(MediaType.TEXT_HTML_VALUE + ";charset=UTF-8");
        resposta.setHeader("Cache-Control", "no-store");
        resposta.setContentLength(pagina.length);
        resposta.getOutputStream().write(pagina);
    }

    private static void escreverProblema(HttpServletResponse resposta, JsonMapper json, String codigo, String detalhe)
            throws IOException {
        resposta.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        var problema = Map.of("type", "about:blank", "status", resposta.getStatus(), "code", codigo,
                "title", resposta.getStatus() == 401 ? "Unauthorized" : "Forbidden", "detail", detalhe);
        resposta.getOutputStream().write(json.writeValueAsBytes(problema));
    }

    private static final class RevalidarSessao extends OncePerRequestFilter {

        private final UsuarioRepository usuarios;

        private RevalidarSessao(UsuarioRepository usuarios) {
            this.usuarios = usuarios;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain cadeia)
                throws ServletException, IOException {
            PrincipalAutenticado principal = IdentidadeAutenticada.extrair(
                    SecurityContextHolder.getContext().getAuthentication());
            if (principal != null && usuarios.findById(principal.identidade().usuarioId())
                    .filter(principal::corresponde).isEmpty()) {
                HttpSession sessao = request.getSession(false);
                if (sessao != null) {
                    try {
                        sessao.invalidate();
                    } catch (IllegalStateException ignorada) {
                        // Uma requisição concorrente já invalidou esta sessão.
                    }
                }
                // Substitui o contexto local sem modificar uma instância compartilhada por requisições concorrentes.
                SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
            }
            cadeia.doFilter(request, response);
        }
    }
}
