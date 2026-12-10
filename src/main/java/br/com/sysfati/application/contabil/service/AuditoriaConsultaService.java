package br.com.sysfati.application.contabil.service;

import br.com.sysfati.application.contabil.dto.EventoAuditoria.Detalhes;
import br.com.sysfati.application.contabil.dto.EventoAuditoria.Filtro;
import br.com.sysfati.application.contabil.dto.EventoAuditoria.Pagina;
import br.com.sysfati.application.contabil.dto.EventoAuditoria;
import br.com.sysfati.domain.contabil.enums.OrigemLancamento;
import br.com.sysfati.domain.contabil.enums.StatusLancamento;
import br.com.sysfati.domain.contabil.enums.TipoPartida;
import br.com.sysfati.domain.contabil.ErroContabil.ParametrosInvalidos;
import br.com.sysfati.domain.contabil.ErroContabil.RegraViolada;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.JsonNode;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class AuditoriaConsultaService {

    private static final Set<String> NUMEROS = Set.of("ano", "mes", "modeloVersao", "numeroContabil",
            "quantidade", "valorComercial", "custoEstoque", "valor", "quantidadePartidas");
    private static final Set<String> REFERENCIAS = Set.of("id", "empresaId", "exercicioId", "exercicioOrigemId",
            "exercicioDestinoId", "periodoId", "lancamentoId", "lancamentoOriginalId", "lancamentoEstornoId", "aberturaId",
            "produtoId", "arquivadaPor");
    private static final Set<String> DATAS = Set.of("inicio", "fim", "data", "dataContabil", "competencia",
            "arquivadaEm");
    private static final Set<String> ESTADOS = Set.of("ABERTO", "ENCERRADO");
    private static final Set<String> ESTADOS_LANCAMENTO = nomes(StatusLancamento.values());
    private static final Set<String> ORIGENS_LANCAMENTO = nomes(OrigemLancamento.values());
    private static final Set<String> TIPOS_PARTIDA = nomes(TipoPartida.values());
    private static final Set<String> ACOES_COM_PARTIDAS = Set.of(
            "CANCELAR_RASCUNHO_MANUAL", "CANCELAR_RASCUNHO_ESTORNO", "REGISTRAR_SALDOS_INICIAIS");
    private static final List<String> ATRIBUTOS_EMPRESA = List.of("razaoSocial", "nomeFantasia", "cnpj");
    private static final Pattern UUID_TEXTO = Pattern.compile(
            "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
    private static final Pattern DATA_TEXTO = Pattern.compile(
            "\\d{4}-\\d{2}(?:-\\d{2}(?:T\\d{2}:\\d{2}:\\d{2}(?:\\.\\d{1,9})?(?:Z|[+-]\\d{2}:\\d{2}))?)?");

    private final ConsultaContabil acesso;
    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public Pagina consultarEmpresa(UUID empresaId, UUID usuarioId, Filtro filtro, Integer pagina, Integer tamanho) {
        acesso.usuarioAtivo(usuarioId);
        acesso.empresaDoUsuario(empresaId, usuarioId);
        return consultar("a.empresa_id = ?", new ArrayList<>(List.of(empresaId)), filtro, pagina, tamanho);
    }

    public Pagina consultarHistoricoPessoal(UUID usuarioId, UUID empresaId, Filtro filtro,
                                           Integer pagina, Integer tamanho) {
        acesso.usuarioAtivo(usuarioId);
        if (empresaId != null) {
            acesso.empresaDoUsuario(empresaId, usuarioId);
            return consultar("a.usuario_id = ? and a.empresa_id = ?",
                    new ArrayList<>(List.of(usuarioId, empresaId)), filtro, pagina, tamanho);
        }
        return consultar("""
                a.usuario_id = ? and (a.empresa_id is null or exists (
                    select 1 from empresa e where e.id = a.empresa_id and e.usuario_id = a.usuario_id))
                """, new ArrayList<>(List.of(usuarioId)), filtro, pagina, tamanho);
    }

    private Pagina consultar(String escopo, List<Object> parametros, Filtro filtro, Integer pagina, Integer tamanho) {
        int numero = pagina == null ? 0 : pagina;
        int limite = tamanho == null ? 50 : tamanho;
        if (numero < 0 || limite < 1 || limite > 100) {
            throw new ParametrosInvalidos("Informe página a partir de zero e tamanho entre 1 e 100.");
        }
        var sql = new StringBuilder("""
                select a.id, a.ocorrido_em, a.acao, a.usuario_id, a.empresa_id, a.entidade, a.entidade_id,
                       a.dados_anteriores, a.dados_novos
                from auditoria_evento a
                where a.acao <> 'LOGIN_REJEITADO' and
                """).append(escopo);
        if (filtro != null) {
            if (filtro.inicio() != null && filtro.fim() != null && filtro.inicio().isAfter(filtro.fim())) {
                throw new RegraViolada("Intervalo de auditoria inválido.");
            }
            adicionar(sql, parametros, "a.ocorrido_em >= ?", filtro.inicio());
            adicionar(sql, parametros, "a.ocorrido_em <= ?", filtro.fim());
            adicionar(sql, parametros, "a.acao = ?", texto(filtro.acao(), 40));
            adicionar(sql, parametros, "a.entidade = ?", texto(filtro.entidade(), 80));
            adicionar(sql, parametros, "a.entidade_id = ?", filtro.entidadeId());
        }
        sql.append(" order by a.ocorrido_em desc, a.id desc limit ? offset ?");
        parametros.add(limite + 1);
        parametros.add((long) numero * limite);

        List<EventoAuditoria> encontrados = jdbc.query(sql.toString(), (rs, linha) -> {
            String acao = rs.getString("acao");
            String entidade = rs.getString("entidade");
            JsonNode anterior = lerDetalhes(rs.getString("dados_anteriores"));
            JsonNode novo = lerDetalhes(rs.getString("dados_novos"));
            return new EventoAuditoria(rs.getObject("id", UUID.class), rs.getObject("ocorrido_em", OffsetDateTime.class),
                    acao, rs.getObject("usuario_id", UUID.class), rs.getObject("empresa_id", UUID.class),
                    entidade, rs.getObject("entidade_id", UUID.class), detalhes(anterior, entidade, acao, null),
                    detalhes(novo, entidade, acao, anterior));
        }, parametros.toArray());
        boolean temProxima = encontrados.size() > limite;
        return new Pagina(numero, limite, temProxima, encontrados.subList(0, Math.min(limite, encontrados.size())));
    }

    private static void adicionar(StringBuilder sql, List<Object> parametros, String condicao, Object valor) {
        if (valor != null) {
            sql.append(" and ").append(condicao);
            parametros.add(valor);
        }
    }

    private static String texto(String valor, int maximo) {
        if (valor == null) {
            return null;
        }
        String texto = valor.strip();
        if (texto.isEmpty() || texto.length() > maximo || texto.indexOf(0) >= 0) {
            throw new ParametrosInvalidos("Filtro textual de auditoria inválido.");
        }
        return texto;
    }

    private JsonNode lerDetalhes(String gravado) {
        return gravado == null ? null
                : json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(gravado);
    }

    private static Detalhes detalhes(JsonNode no, String entidade, String acao, JsonNode anterior) {
        if (no == null) {
            return null;
        }
        if (no.isArray()) {
            List<Map<String, String>> competencias = new ArrayList<>();
            for (JsonNode item : no) {
                if (item.isObject() && item.path("mes").isIntegralNumber()) {
                    competencias.add(campos(item));
                }
            }
            return competencias.isEmpty() ? null : new Detalhes(Map.of(), competencias, List.of());
        }
        Map<String, String> campos = campos(no);
        List<Map<String, String>> partidas = List.of();
        if ("LANCAMENTO_CONTABIL".equals(entidade) || "PARTIDA_CONTABIL".equals(entidade)) {
            selecionarTexto(no, campos, Set.of("status", "statusOriginal"), ESTADOS_LANCAMENTO::contains);
            selecionarTexto(no, campos, Set.of("origem"), ORIGENS_LANCAMENTO::contains);
            if ("PARTIDA_CONTABIL".equals(entidade)) {
                campos.putAll(partida(no));
            } else if (ACOES_COM_PARTIDAS.contains(acao) && no.path("partidas").isArray()) {
                partidas = new ArrayList<>();
                for (JsonNode item : no.path("partidas")) {
                    var dados = partida(item);
                    if (dados.size() == 4) {
                        partidas.add(dados);
                    }
                }
            }
        } else if ("produto_estoque".equals(entidade)) {
            if ("CADASTRAR_PRODUTO".equals(acao)) {
                selecionarTexto(no, campos, Set.of("codigo", "descricao", "unidade"), valor -> !valor.isBlank());
            }
            if (no.path("ativo").isBoolean()) {
                campos.put("ativo", no.path("ativo").toString());
            }
        } else if ("EMPRESA".equals(entidade) && "ATUALIZAR_EMPRESA".equals(acao)
                && anterior != null && anterior.isObject() && no.isObject()) {
            for (String atributo : ATRIBUTOS_EMPRESA) {
                if (!no.path(atributo).equals(anterior.path(atributo))) {
                    campos.put(atributo + "Alterado", "true");
                }
            }
        }
        return campos.isEmpty() && partidas.isEmpty() ? null : new Detalhes(campos, List.of(), partidas);
    }

    private static Map<String, String> partida(JsonNode no) {
        Map<String, String> dados = new HashMap<>();
        selecionarTexto(no, dados, Set.of("id", "contaId"), valor -> UUID_TEXTO.matcher(valor).matches());
        selecionarTexto(no, dados, Set.of("tipo"), TIPOS_PARTIDA::contains);
        if (no.path("valor").isNumber()) {
            dados.put("valor", no.path("valor").decimalValue().toPlainString());
        }
        return dados;
    }

    private static Set<String> nomes(Enum<?>[] valores) {
        return Set.copyOf(Arrays.stream(valores).map(Enum::name).toList());
    }

    private static Map<String, String> campos(JsonNode no) {
        Map<String, String> selecionados = new HashMap<>();
        NUMEROS.forEach(campo -> {
            if (no.path(campo).isNumber()) {
                selecionados.put(campo, no.path(campo).toString());
            }
        });
        for (String campo : List.of("ativa")) {
            if (no.path(campo).isBoolean()) {
                selecionados.put(campo, no.path(campo).toString());
            }
        }
        selecionarTexto(no, selecionados, REFERENCIAS, valor -> UUID_TEXTO.matcher(valor).matches());
        selecionarTexto(no, selecionados, DATAS, valor -> DATA_TEXTO.matcher(valor).matches());
        selecionarTexto(no, selecionados, Set.of("status", "situacao"), ESTADOS::contains);
        return selecionados;
    }

    private static void selecionarTexto(JsonNode no, Map<String, String> selecionados, Set<String> campos,
                                        Predicate<String> aceitar) {
        for (String campo : campos) {
            JsonNode valor = no.path(campo);
            if (valor.isString() && aceitar.test(valor.asString())) {
                selecionados.put(campo, valor.asString());
            }
        }
    }
}
