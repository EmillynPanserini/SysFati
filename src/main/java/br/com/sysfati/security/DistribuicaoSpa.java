package br.com.sysfati.security;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Arrays;
import java.util.stream.Stream;

@Configuration(proxyBeanMethods = false)
@Profile({"prod", "local"})
class DistribuicaoSpa implements WebMvcConfigurer {

    private static final String INDEX = "/index.html";
    private static final String FAVICON = "/favicon.svg";
    private static final String UUID = "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}";
    private static final String ID = "/{id:" + UUID + "}";
    private static final String LANCAMENTO = "/lancamentos/{empresaId:" + UUID + "}" + ID;
    private static final String[] ROTAS = {
            "/", "/login", "/cadastro", "/empresas", "/empresas/nova", "/empresas" + ID,
            "/empresas" + ID + "/editar", "/plano-contas", "/lancamentos", "/lancamentos/novo",
            LANCAMENTO, LANCAMENTO + "/estornar", "/saldos-iniciais", "/relatorios",
            "/estoque", "/estoque/produtos", "/estoque/movimentos", "/estoque/peps", "/estoque/posicao",
            "/estoque/produtos" + ID, "/estoque/inicial", "/fechamento", "/auditoria", "/auditoria/pessoal", "/conta"
    };
    private static final String[] ESTATICOS = {
            INDEX, FAVICON, "/assets/{arquivo:[a-zA-Z0-9_-]+\\.(?:js|css|png|woff2?)}",
            "/licencas/inter-OFL.txt", "/licencas/dm-serif-display-OFL.txt", "/licencas/dependencias.txt"
    };

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        for (String rota : ROTAS) {
            registry.addViewController(rota).setViewName("forward:" + INDEX);
        }
    }

    RequestMatcher recursosPublicos() {
        var caminhos = PathPatternRequestMatcher.withDefaults();
        var leitura = Stream.of(HttpMethod.GET, HttpMethod.HEAD)
                .flatMap(metodo -> Stream.concat(Arrays.stream(ROTAS), Arrays.stream(ESTATICOS))
                        .map(caminho -> caminhos.matcher(metodo, caminho)))
                .toList();
        var paginaErro = caminhos.matcher("/error");
        return request -> {
            if (request.getDispatcherType() == DispatcherType.ERROR) {
                Object origem = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
                return paginaErro.matches(request) && origem instanceof String uri
                        && (uri.equals(request.getContextPath() + INDEX)
                        || uri.equals(request.getContextPath() + FAVICON)
                        || uri.startsWith(request.getContextPath() + "/assets/")
                        || uri.startsWith(request.getContextPath() + "/licencas/"));
            }
            return leitura.stream().anyMatch(matcher -> matcher.matches(request));
        };
    }
}
