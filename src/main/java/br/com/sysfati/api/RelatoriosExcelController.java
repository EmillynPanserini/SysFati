package br.com.sysfati.api;

import br.com.sysfati.application.contabil.service.*;
import br.com.sysfati.infrastructure.excel.RelatoriosExcel;
import br.com.sysfati.domain.contabil.ErroContabil.RegraViolada;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDate;
import java.util.*;
import static br.com.sysfati.api.ApiContabil.usuarioId;

@RestController
@RequestMapping(ApiContabil.BASE + "/empresas/{empresaId}/exercicios/{exercicioId}/relatorios")
@RequiredArgsConstructor
class RelatoriosExcelController {
    private final LivroDiarioService diario;
    private final LivroRazaoService razao;
    private final BalanceteService balancete;
    private final BalancoPatrimonialService balanco;
    private final DreService dre;
    private final DfcService dfc;

    @GetMapping("/{tipo}/excel")
    Map<String, String> emitir(@PathVariable UUID empresaId, @PathVariable UUID exercicioId, @PathVariable String tipo,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate inicio,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fim,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dataBase,
            @RequestParam(required = false) UUID contaId) {
        Record dados = switch (tipo) {
            case "diario" -> diario.emitir(empresaId, usuarioId(), exercicioId, inicio, fim);
            case "razao" -> razao.emitirIdentificado(empresaId, usuarioId(), exercicioId, inicio, fim, contaId);
            case "balancete" -> balancete.emitir(empresaId, usuarioId(), exercicioId, inicio, fim);
            case "bp" -> balanco.emitir(empresaId, usuarioId(), exercicioId, dataBase);
            case "dre" -> dre.emitir(empresaId, usuarioId(), exercicioId, inicio, fim);
            case "dfc" -> dfc.emitir(empresaId, usuarioId(), exercicioId, inicio, fim);
            default -> throw new RegraViolada("Relatório indisponível.");
        };
        return Map.of("arquivo", RelatoriosExcel.gerar(dados), "nome", nome(dados));
    }

    /** Mesmo padrão dos PDFs ({@link NomesArquivo}): documento, empresa e recorte, sem identificadores internos. */
    static String nome(Record dados) {
        return switch (dados) {
            case br.com.sysfati.application.contabil.dto.LivroDiario d ->
                    NomesArquivo.intervalo("diario", d.empresa().razaoSocial(), d.inicio(), d.fim(), "xlsx");
            case br.com.sysfati.application.contabil.dto.LivroRazaoIdentificado d ->
                    NomesArquivo.intervalo(RelatoriosPdfController.documentoRazao(d), d.empresa().razaoSocial(),
                            d.inicio(), d.fim(), "xlsx");
            case br.com.sysfati.application.contabil.dto.Balancete d ->
                    NomesArquivo.intervalo("balancete", d.empresa().razaoSocial(), d.inicio(), d.fim(), "xlsx");
            case br.com.sysfati.application.contabil.dto.BalancoPatrimonial d ->
                    NomesArquivo.naData("bp", d.empresa().razaoSocial(), d.dataBase(), "xlsx");
            case br.com.sysfati.application.contabil.dto.Dre d ->
                    NomesArquivo.intervalo("dre", d.empresa().razaoSocial(), d.inicio(), d.fim(), "xlsx");
            case br.com.sysfati.application.contabil.dto.Dfc d ->
                    NomesArquivo.intervalo("dfc", d.empresa().razaoSocial(), d.inicio(), d.fim(), "xlsx");
            default -> throw new RegraViolada("Relatório indisponível.");
        };
    }
}
