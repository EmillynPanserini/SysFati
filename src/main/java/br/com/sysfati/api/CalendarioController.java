package br.com.sysfati.api;

import br.com.sysfati.application.contabil.dto.CalendarioContabil.Competencia;
import br.com.sysfati.application.contabil.dto.CalendarioContabil.Exercicio;
import br.com.sysfati.application.contabil.dto.Pagina;
import br.com.sysfati.application.contabil.dto.PlanoContabil;
import br.com.sysfati.application.contabil.service.CalendarioContabilService;
import br.com.sysfati.application.contabil.service.PlanoContasService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.Valid;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

import static br.com.sysfati.api.ApiContabil.usuarioId;

@RestController
@RequestMapping(ApiContabil.BASE + "/empresas/{empresaId}")
@RequiredArgsConstructor
class CalendarioController {

    private final CalendarioContabilService calendario;
    private final PlanoContasService planos;

    @GetMapping("/plano-contas")
    PlanoContabil consultarPlano(@PathVariable("empresaId") UUID empresaId) {
        return planos.consultar(empresaId, usuarioId());
    }

    @GetMapping("/exercicios")
    Pagina<Exercicio> listar(
            @PathVariable("empresaId") UUID empresaId,
            @RequestParam(name = "pagina", defaultValue = "0") int pagina,
            @RequestParam(name = "tamanho", defaultValue = "50") int tamanho) {
        return calendario.listarExercicios(empresaId, usuarioId(), Paginacao.de(pagina, tamanho));
    }

    @GetMapping("/exercicios/{exercicioId}")
    Exercicio consultar(@PathVariable("empresaId") UUID empresaId, @PathVariable("exercicioId") UUID exercicioId) {
        return calendario.consultarExercicio(empresaId, usuarioId(), exercicioId);
    }

    @PostMapping("/exercicios/inicial")
    ResponseEntity<Exercicio> criarInicial(
            @PathVariable("empresaId") UUID empresaId,
            @Valid @RequestBody Inicio dados) {
        var resultado = calendario.criarInicial(empresaId, usuarioId(), dados.inicioEscrituracao());
        return ResponseEntity.created(UriComponentsBuilder.fromPath(ApiContabil.BASE + "/empresas/{empresaId}/exercicios/{id}")
                .buildAndExpand(empresaId, resultado.id()).toUri()).body(resultado);
    }

    @PostMapping("/exercicios")
    ResponseEntity<Exercicio> criarSucessor(
            @PathVariable("empresaId") UUID empresaId,
            @Valid @RequestBody Sucessor dados) {
        var resultado = calendario.criarSucessor(empresaId, usuarioId(), dados.ano());
        return ResponseEntity.created(UriComponentsBuilder.fromPath(ApiContabil.BASE + "/empresas/{empresaId}/exercicios/{id}")
                .buildAndExpand(empresaId, resultado.id()).toUri()).body(resultado);
    }

    @GetMapping("/exercicios/{exercicioId}/periodos")
    List<Competencia> listarCompetencias(
            @PathVariable("empresaId") UUID empresaId,
            @PathVariable("exercicioId") UUID exercicioId) {
        return calendario.listarCompetencias(empresaId, usuarioId(), exercicioId);
    }

    @GetMapping("/exercicios/{exercicioId}/periodos/{periodoId}")
    Competencia consultarCompetencia(
            @PathVariable("empresaId") UUID empresaId,
            @PathVariable("exercicioId") UUID exercicioId,
            @PathVariable("periodoId") UUID periodoId) {
        return calendario.consultarCompetencia(empresaId, usuarioId(), exercicioId, periodoId);
    }

    @PostMapping("/exercicios/{exercicioId}/periodos")
    List<Competencia> provisionar(
            @PathVariable("empresaId") UUID empresaId,
            @PathVariable("exercicioId") UUID exercicioId,
            @Valid @RequestBody Inicio dados) {
        return calendario.provisionarCompetencias(empresaId, usuarioId(), exercicioId, dados.inicioEscrituracao());
    }

    record Inicio(@NotNull YearMonth inicioEscrituracao) implements EntradaApi {}

    record Sucessor(@NotNull @Min(1900) @Max(9999) Integer ano) implements EntradaApi {}
}
