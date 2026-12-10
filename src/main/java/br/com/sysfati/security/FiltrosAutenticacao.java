package br.com.sysfati.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static br.com.sysfati.security.AutenticacaoController.BASE;
import static br.com.sysfati.security.LimiteAutenticacao.Rota;

final class FiltrosAutenticacao {

    private static final RequestMatcher CSRF = rota(HttpMethod.GET, "/csrf");
    private static final List<Post> POSTS = List.of(
            new Post(rota(HttpMethod.POST, "/cadastro"), Rota.CADASTRO),
            // Rota existente só no perfil demo; fora dele a autorização a recusa (403).
            new Post(rota(HttpMethod.POST, "/demo"), Rota.CADASTRO),
            new Post(rota(HttpMethod.POST, "/login"), Rota.LOGIN),
            new Post(rota(HttpMethod.POST, "/senha"), Rota.SENHA),
            new Post(rota(HttpMethod.POST, "/logout"), null));

    private FiltrosAutenticacao() {}

    static OncePerRequestFilter protegerEntrada(LimiteAutenticacao limite, int maximoBytes) {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain cadeia)
                    throws ServletException, IOException {
                if (CSRF.matches(request)) {
                    if (contabilizar(limite, Rota.CSRF, request, response)) {
                        cadeia.doFilter(request, response);
                    }
                    return;
                }
                if (buscarPost(request) == null) {
                    cadeia.doFilter(request, response);
                    return;
                }
                if (!contabilizar(limite, Rota.VOLUME_POST, request, response)) {
                    return;
                }
                if (request.getContentLengthLong() > maximoBytes) {
                    response.setStatus(413);
                    return;
                }
                byte[] corpo = request.getInputStream().readNBytes(maximoBytes + 1);
                if (corpo.length > maximoBytes) {
                    response.setStatus(413);
                    return;
                }
                cadeia.doFilter(new RequisicaoLimitada(request, corpo), response);
            }
        };
    }

    static OncePerRequestFilter contabilizarAposCsrf(LimiteAutenticacao limite) {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain cadeia)
                    throws ServletException, IOException {
                Post post = buscarPost(request);
                if (post == null || post.cota() == null) {
                    cadeia.doFilter(request, response);
                    return;
                }
                LimiteAutenticacao.Processamento processamento;
                try {
                    processamento = limite.reservarProcessamento();
                } catch (LimiteAutenticacao.Excedido e) {
                    rejeitarPorLimite(response, e);
                    return;
                }
                try (processamento) {
                    if (contabilizar(limite, post.cota(), request, response)) {
                        cadeia.doFilter(request, response);
                    }
                }
            }
        };
    }

    private static boolean contabilizar(LimiteAutenticacao limite, Rota rota,
                                        HttpServletRequest request, HttpServletResponse response) {
        try {
            limite.contabilizar(rota, request.getRemoteAddr());
            return true;
        } catch (LimiteAutenticacao.Excedido e) {
            rejeitarPorLimite(response, e);
            return false;
        }
    }

    private static void rejeitarPorLimite(HttpServletResponse response, LimiteAutenticacao.Excedido erro) {
        response.setStatus(429);
        response.setHeader("Retry-After", erro.retryAfter());
    }

    private static Post buscarPost(HttpServletRequest request) {
        return POSTS.stream().filter(post -> post.matcher().matches(request)).findFirst().orElse(null);
    }

    private static RequestMatcher rota(HttpMethod metodo, String caminho) {
        return PathPatternRequestMatcher.withDefaults().matcher(metodo, BASE + caminho);
    }

    private record Post(RequestMatcher matcher, Rota cota) {}

    private static final class RequisicaoLimitada extends HttpServletRequestWrapper {

        private final ServletInputStream entrada;
        private final byte[] corpo;

        private RequisicaoLimitada(HttpServletRequest request, byte[] corpo) {
            super(request);
            this.corpo = corpo;
            var buffer = new ByteArrayInputStream(corpo);
            entrada = new ServletInputStream() {
                @Override
                public int read() {
                    return buffer.read();
                }

                @Override
                public int read(byte[] bytes, int inicio, int tamanho) {
                    return buffer.read(bytes, inicio, tamanho);
                }

                @Override
                public boolean isFinished() {
                    return buffer.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException("Leitura síncrona nas rotas de autenticação.");
                }
            };
        }

        @Override
        public ServletInputStream getInputStream() {
            return entrada;
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(entrada, charset()));
        }

        @Override
        public String getParameter(String nome) {
            String valor = super.getParameter(nome);
            String tipo = getContentType();
            if (valor != null || tipo == null
                    || !MediaType.APPLICATION_FORM_URLENCODED_VALUE.equalsIgnoreCase(tipo.split(";", 2)[0].trim())) {
                return valor;
            }
            // Mantém o token de formulários de logout após a leitura antecipada do corpo.
            try {
                Charset charset = charset();
                for (String campo : new String(corpo, charset).split("&")) {
                    String[] partes = campo.split("=", 2);
                    if (URLDecoder.decode(partes[0], charset).equals(nome)) {
                        return partes.length == 2 ? URLDecoder.decode(partes[1], charset) : "";
                    }
                }
            } catch (IllegalArgumentException ignorado) {
                // Formulário inválido equivale à ausência de um token CSRF válido.
            }
            return null;
        }

        private Charset charset() {
            String nome = getCharacterEncoding();
            return nome == null ? StandardCharsets.UTF_8 : Charset.forName(nome);
        }
    }
}
