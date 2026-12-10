package br.com.sysfati.api;

import br.com.sysfati.security.IdentidadeAutenticada;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.util.Arrays;
import java.util.UUID;

public final class ApiContabil {

    static final String BASE = "/api/v1";

    private ApiContabil() {}

    static UUID usuarioId() {
        return IdentidadeAutenticada.atual().usuarioId();
    }

    public static RequestMatcher rotas() {
        return new OrRequestMatcher(
                rotas(HttpMethod.GET,
                        "/empresas/{empresaId}/exercicios/{exercicioId}/saldos-iniciais",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/fechamento",
                        "/empresas/{empresaId}/operacoes-lancamento/{operacaoId}",
                        "/empresas",
                        "/empresas/{empresaId}",
                        "/empresas/{empresaId}/plano-contas",
                        "/empresas/{empresaId}/plano-contas/excel",
                        "/empresas/{empresaId}/exercicios",
                        "/empresas/{empresaId}/exercicios/{exercicioId}",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/periodos",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/periodos/{periodoId}",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/relatorios/diario",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/relatorios/balancete",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/relatorios/dre",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/relatorios/dfc",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/relatorios/dfc/pdf",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/relatorios/diario/excel",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/relatorios/razao/excel",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/relatorios/balancete/excel",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/relatorios/bp/excel",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/relatorios/dre/excel",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/relatorios/dfc/excel",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/relatorios/razao",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/relatorios/bp",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/relatorios/historico/pdf",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/relatorios/diario/pdf",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/relatorios/razao/pdf",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/relatorios/balancete/pdf",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/relatorios/bp/pdf",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/relatorios/dre/pdf",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/conciliacao",
                        "/empresas/{empresaId}/auditoria",
                        "/auditoria/pessoal",
                        "/empresas/{empresaId}/lancamentos",
                        "/empresas/{empresaId}/lancamentos/{lancamentoId}",
                        "/empresas/{empresaId}/estoque/produtos",
                        "/empresas/{empresaId}/estoque/produtos/{produtoId}",
                        "/empresas/{empresaId}/estoque/posicao",
                        "/empresas/{empresaId}/estoque/produtos/{produtoId}/saidas/{saidaId}/alocacoes"),
                rotas(HttpMethod.POST,
                        "/empresas/{empresaId}/exercicios/{exercicioId}/fechamento",
                        "/empresas/{empresaId}/operacoes-lancamento/{operacaoId}",
                        "/empresas/{empresaId}/plano-contas/contas",
                        "/empresas/{empresaId}/plano-contas/importacao",
                        "/empresas",
                        "/empresas/{empresaId}/arquivamento",
                        "/empresas/{empresaId}/reativacao",
                        "/empresas/{empresaId}/exercicios/inicial",
                        "/empresas/{empresaId}/exercicios",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/periodos",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/periodos/{periodoId}/encerramento",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/encerramento",
                        "/empresas/{empresaId}/lancamentos",
                        "/empresas/{empresaId}/lancamentos/{lancamentoId}/partidas",
                        "/empresas/{empresaId}/lancamentos/{lancamentoId}/confirmacao",
                        "/empresas/{empresaId}/lancamentos/{lancamentoId}/classificacao-dfc",
                        "/empresas/{empresaId}/lancamentos/{lancamentoId}/estornos",
                        "/empresas/{empresaId}/estornos/{estornoId}/confirmacao",
                        "/empresas/{empresaId}/exercicios/{exercicioId}/saldos-iniciais",
                        "/empresas/{empresaId}/estoque/produtos",
                        "/empresas/{empresaId}/estoque/compras",
                        "/empresas/{empresaId}/estoque/vendas",
                        "/empresas/{empresaId}/estoque/saldos-iniciais",
                        "/empresas/{empresaId}/estoque/movimentos/{movimentoId}/estornos"),
                rotas(HttpMethod.PATCH,
                        "/empresas/{empresaId}",
                        "/empresas/{empresaId}/estoque/produtos/{produtoId}"),
                rotas(HttpMethod.DELETE,
                        "/empresas/{empresaId}/lancamentos/{lancamentoId}",
                        "/empresas/{empresaId}/lancamentos/{lancamentoId}/partidas/{partidaId}",
                        "/empresas/{empresaId}/estornos/{estornoId}"));
    }

    private static RequestMatcher rotas(HttpMethod metodo, String... caminhos) {
        var matcher = PathPatternRequestMatcher.withDefaults();
        return new OrRequestMatcher(Arrays.stream(caminhos)
                .<RequestMatcher>map(caminho -> matcher.matcher(metodo, BASE + caminho))
                .toList());
    }
}
