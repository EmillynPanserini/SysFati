package br.com.sysfati.api;

import br.com.sysfati.application.contabil.dto.AberturaConfirmada;
import br.com.sysfati.application.contabil.dto.AberturaContabil.SaldoPorConta;
import br.com.sysfati.application.contabil.dto.AberturaContabil;
import br.com.sysfati.application.contabil.dto.LancamentoConsultado.Detalhe;
import br.com.sysfati.application.contabil.dto.LancamentoConsultado.Partida;
import br.com.sysfati.application.contabil.dto.LancamentoConsultado.Resumo;
import br.com.sysfati.application.contabil.dto.Pagina;
import br.com.sysfati.application.contabil.service.LancamentoConsultaService;
import br.com.sysfati.application.contabil.service.LancamentoContabilService;
import br.com.sysfati.domain.contabil.enums.StatusLancamento;
import br.com.sysfati.domain.contabil.enums.TipoPartida;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

import static br.com.sysfati.api.ApiContabil.usuarioId;

@RestController
@RequestMapping(ApiContabil.BASE + "/empresas/{empresaId}")
@RequiredArgsConstructor
class LancamentosController {

    private final LancamentoContabilService lancamentos;
    private final LancamentoConsultaService consultas;
    private final br.com.sysfati.application.contabil.service.DfcService dfc;

    @GetMapping("/exercicios/{exercicioId}/saldos-iniciais")
    java.util.Map<String, Object> elegibilidade(@PathVariable UUID empresaId, @PathVariable UUID exercicioId) {
        return lancamentos.elegibilidadeAbertura(empresaId, usuarioId(), exercicioId);
    }

    @PostMapping("/lancamentos/{lancamentoId}/classificacao-dfc")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    void classificarDfc(@PathVariable UUID empresaId, @PathVariable UUID lancamentoId,
                        @RequestBody br.com.sysfati.application.contabil.service.DfcService.Alocacao valores) {
        dfc.classificar(empresaId, usuarioId(), lancamentoId, valores);
    }

    @GetMapping("/lancamentos")
    Pagina<Resumo> listar(
            @PathVariable("empresaId") UUID empresaId,
            @RequestParam("exercicioId") UUID exercicioId,
            @RequestParam(name = "periodoId", required = false) UUID periodoId,
            @RequestParam(name = "status", required = false) StatusLancamento status,
            @RequestParam(name = "inicio", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate inicio,
            @RequestParam(name = "fim", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fim,
            @RequestParam(name = "pagina", defaultValue = "0") int pagina,
            @RequestParam(name = "tamanho", defaultValue = "50") int tamanho) {
        return consultas.listar(empresaId, usuarioId(), exercicioId, periodoId, status, inicio, fim,
                Paginacao.de(pagina, tamanho));
    }

    @GetMapping("/lancamentos/{lancamentoId}")
    Detalhe consultar(@PathVariable("empresaId") UUID empresaId, @PathVariable("lancamentoId") UUID lancamentoId) {
        return consultas.consultar(empresaId, usuarioId(), lancamentoId);
    }

    @PostMapping("/lancamentos")
    ResponseEntity<Resumo> criar(@PathVariable("empresaId") UUID empresaId, @Valid @RequestBody Rascunho dados) {
        var resultado = Resumo.de(lancamentos.criarRascunho(empresaId, usuarioId(), dados.exercicioId(), dados.periodoId(),
                dados.data(), dados.historico()));
        return ResponseEntity.created(UriComponentsBuilder.fromPath(ApiContabil.BASE + "/empresas/{empresaId}/lancamentos/{lancamentoId}")
                .buildAndExpand(empresaId, resultado.id()).toUri()).body(resultado);
    }

    @PostMapping("/lancamentos/{lancamentoId}/partidas")
    @ResponseStatus(HttpStatus.CREATED)
    Partida adicionarPartida(
            @PathVariable("empresaId") UUID empresaId,
            @PathVariable("lancamentoId") UUID lancamentoId,
            @Valid @RequestBody NovaPartida dados) {
        return Partida.de(lancamentos.adicionarPartida(empresaId, usuarioId(), lancamentoId, dados.contaId(),
                dados.tipo(), dados.valor(), dados.historico()));
    }

    @DeleteMapping("/lancamentos/{lancamentoId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void cancelarRascunho(@PathVariable("empresaId") UUID empresaId,
                          @PathVariable("lancamentoId") UUID lancamentoId) {
        lancamentos.cancelarRascunho(empresaId, usuarioId(), lancamentoId);
    }

    @DeleteMapping("/lancamentos/{lancamentoId}/partidas/{partidaId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removerPartida(
            @PathVariable("empresaId") UUID empresaId,
            @PathVariable("lancamentoId") UUID lancamentoId,
            @PathVariable("partidaId") UUID partidaId) {
        lancamentos.removerPartida(empresaId, usuarioId(), lancamentoId, partidaId);
    }

    @PostMapping("/lancamentos/{lancamentoId}/confirmacao")
    Resumo confirmar(@PathVariable("empresaId") UUID empresaId, @PathVariable("lancamentoId") UUID lancamentoId) {
        return Resumo.de(lancamentos.confirmarLancamento(empresaId, usuarioId(), lancamentoId));
    }

    @PostMapping("/lancamentos/{lancamentoId}/estornos")
    ResponseEntity<Resumo> criarEstorno(
            @PathVariable("empresaId") UUID empresaId,
            @PathVariable("lancamentoId") UUID lancamentoId,
            @Valid @RequestBody Estorno dados) {
        var resultado = Resumo.de(lancamentos.criarRascunhoEstorno(empresaId, usuarioId(), lancamentoId,
                dados.exercicioDestinoId(), dados.periodoDestinoId(), dados.data(), dados.historico()));
        return ResponseEntity.created(UriComponentsBuilder.fromPath(ApiContabil.BASE + "/empresas/{empresaId}/lancamentos/{lancamentoId}")
                .buildAndExpand(empresaId, resultado.id()).toUri()).body(resultado);
    }

    @PostMapping("/estornos/{estornoId}/confirmacao")
    Resumo confirmarEstorno(@PathVariable("empresaId") UUID empresaId, @PathVariable("estornoId") UUID estornoId) {
        return Resumo.de(lancamentos.confirmarEstorno(empresaId, usuarioId(), estornoId));
    }

    @DeleteMapping("/estornos/{estornoId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void cancelarEstorno(@PathVariable("empresaId") UUID empresaId, @PathVariable("estornoId") UUID estornoId) {
        lancamentos.cancelarRascunhoEstorno(empresaId, usuarioId(), estornoId);
    }

    @PostMapping("/exercicios/{exercicioId}/saldos-iniciais")
    ResponseEntity<AberturaConfirmada> registrarSaldos(
            @PathVariable("empresaId") UUID empresaId,
            @PathVariable("exercicioId") UUID exercicioId,
            @Valid @RequestBody Abertura dados) {
        var resultado = lancamentos.registrarSaldosIniciais(new AberturaContabil(empresaId, usuarioId(), exercicioId,
                dados.periodoId(), dados.data(), dados.historico(), dados.saldos().stream().map(SaldoEntrada::comando).toList()));
        return ResponseEntity.created(UriComponentsBuilder.fromPath(ApiContabil.BASE + "/empresas/{empresaId}/lancamentos/{lancamentoId}")
                .buildAndExpand(empresaId, resultado.lancamentoId()).toUri()).body(resultado);
    }

    record Rascunho(@NotNull UUID exercicioId, @NotNull UUID periodoId, @NotNull LocalDate data,
                    @NotBlank @Pattern(regexp = TEXTO_SEM_NUL) String historico) implements EntradaApi {}

    record NovaPartida(@NotNull UUID contaId, @NotNull TipoPartida tipo, @NotNull @Positive BigDecimal valor,
                       @Pattern(regexp = TEXTO_SEM_NUL) String historico) implements EntradaApi {}

    record Estorno(@NotNull UUID exercicioDestinoId, @NotNull UUID periodoDestinoId,
                   @NotNull LocalDate data, @NotBlank @Pattern(regexp = TEXTO_SEM_NUL) String historico) implements EntradaApi {}

    record Abertura(@NotNull UUID periodoId, @NotNull LocalDate data, @NotBlank @Pattern(regexp = TEXTO_SEM_NUL) String historico,
                    @NotEmpty List<@NotNull @Valid SaldoEntrada> saldos) implements EntradaApi {}

    record SaldoEntrada(@NotNull UUID contaId, @NotNull TipoPartida tipo, @NotNull @Positive BigDecimal valor) {
        SaldoPorConta comando() {
            return new SaldoPorConta(contaId, tipo, valor);
        }
    }
}
