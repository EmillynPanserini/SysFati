package br.com.sysfati.api;

import br.com.sysfati.domain.contabil.ErroContabil.Conflito;
import br.com.sysfati.domain.contabil.ErroContabil.Invariante;
import br.com.sysfati.domain.contabil.ErroContabil.ParametrosInvalidos;
import br.com.sysfati.domain.contabil.ErroContabil.RecursoIndisponivel;
import br.com.sysfati.domain.contabil.ErroContabil.RegraViolada;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Slf4j
@RestControllerAdvice(basePackageClasses = ApiContabil.class)
class ErrosApi extends ResponseEntityExceptionHandler {

    private static final Set<String> CHAVES_CADASTRAIS = Set.of(
            "uk_empresa_cnpj", "produto_estoque_empresa_id_codigo_key");

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception erro, Object corpo, HttpHeaders headers,
                                                             HttpStatusCode status, WebRequest request) {
        var problema = problema(status, "REQUISICAO_INVALIDA", "Verifique o formato e os parâmetros da requisição.");
        if (erro instanceof MethodArgumentNotValidException invalidos) {
            problema.setProperty("fieldErrors", invalidos.getBindingResult().getFieldErrors().stream()
                    .map(campo -> Map.of("field", campo.getField(), "message", "Valor inválido."))
                    .distinct().toList());
        }
        var resposta = new HttpHeaders();
        resposta.putAll(headers);
        resposta.setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        return super.handleExceptionInternal(erro, problema, resposta, status, request);
    }

    @ExceptionHandler(ParametrosInvalidos.class)
    ProblemDetail parametrosInvalidos(ParametrosInvalidos erro) {
        return problema(HttpStatus.BAD_REQUEST, "PARAMETROS_INVALIDOS", erro.getMessage());
    }

    @ExceptionHandler(Paginacao.EntradaInvalida.class)
    ProblemDetail paginacao() {
        return problema(HttpStatus.BAD_REQUEST, "PAGINACAO_INVALIDA", "Informe página válida e tamanho entre 1 e 100.");
    }

    @ExceptionHandler(AuthenticationException.class)
    ProblemDetail autenticacao() {
        return problema(HttpStatus.UNAUTHORIZED, "AUTENTICACAO_NECESSARIA", "Entre na sua conta para continuar.");
    }

    @ExceptionHandler(RecursoIndisponivel.class)
    ProblemDetail indisponivel() {
        return problema(HttpStatus.NOT_FOUND, "RECURSO_INDISPONIVEL", "Recurso não encontrado.");
    }

    @ExceptionHandler({RegraViolada.class, Invariante.class})
    ProblemDetail regra(RuntimeException erro) {
        return problema(HttpStatus.UNPROCESSABLE_CONTENT, "REGRA_CONTABIL", erro.getMessage());
    }

    @ExceptionHandler(Conflito.class)
    ProblemDetail conflito(Conflito erro) {
        return problema(HttpStatus.CONFLICT, "CONFLITO_ESTADO", erro.getMessage());
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ProblemDetail integridade(DataIntegrityViolationException erro) {
        for (Throwable causa = erro.getCause(); causa != null; causa = causa.getCause()) {
            if (causa instanceof ConstraintViolationException violacao
                    && "23505".equals(violacao.getSQLState())
                    && violacao.getConstraintName() != null
                    && CHAVES_CADASTRAIS.contains(violacao.getConstraintName())) {
                return problema(HttpStatus.CONFLICT, "CADASTRO_INDISPONIVEL",
                        "Não foi possível concluir o cadastro com os dados informados.");
            }
        }
        return inesperado(erro);
    }

    @ExceptionHandler(Exception.class)
    ProblemDetail inesperado(Exception erro) {
        UUID referencia = UUID.randomUUID();
        log.error("Falha na API contábil [{}], tipo {}", referencia, erro.getClass().getName());
        var problema = problema(HttpStatus.INTERNAL_SERVER_ERROR, "ERRO_INTERNO", "Não foi possível concluir a operação.");
        problema.setProperty("correlationId", referencia);
        return problema;
    }

    private static ProblemDetail problema(HttpStatusCode status, String codigo, String detalhe) {
        var problema = ProblemDetail.forStatusAndDetail(status, detalhe);
        problema.setProperty("code", codigo);
        return problema;
    }
}
