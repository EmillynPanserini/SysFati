package br.com.sysfati.api;

import br.com.sysfati.application.contabil.service.BalanceteService;
import br.com.sysfati.application.contabil.service.BalancoPatrimonialService;
import br.com.sysfati.application.contabil.service.DreService;
import br.com.sysfati.application.contabil.service.LancamentoConsultaService;
import br.com.sysfati.application.contabil.service.LivroDiarioService;
import br.com.sysfati.application.contabil.service.LivroRazaoService;
import br.com.sysfati.infrastructure.pdf.RelatoriosPdf;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

import static br.com.sysfati.api.ApiContabil.usuarioId;

@RestController
@RequestMapping(ApiContabil.BASE + "/empresas/{empresaId}/exercicios/{exercicioId}/relatorios")
@RequiredArgsConstructor
class RelatoriosPdfController {

    private final LancamentoConsultaService lancamentos;
    private final LivroDiarioService diario;
    private final LivroRazaoService razao;
    private final BalanceteService balancete;
    private final BalancoPatrimonialService balanco;
    private final DreService dre;
    private final br.com.sysfati.application.contabil.service.DfcService dfc;
    private final RelatoriosPdf pdf;

    @GetMapping(path = "/dfc/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> dfc(@PathVariable UUID empresaId, @PathVariable UUID exercicioId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate inicio,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fim) {
        var dados = dfc.emitir(empresaId, usuarioId(), exercicioId, inicio, fim);
        return resposta(NomesArquivo.intervalo("dfc", dados.empresa().razaoSocial(), dados.inicio(), dados.fim(), "pdf"),
                pdf.dfc(dados));
    }

    @GetMapping(path = "/historico/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> historico(
            @PathVariable("empresaId") UUID empresaId,
            @PathVariable("exercicioId") UUID exercicioId,
            @RequestParam(name = "inicio", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate inicio,
            @RequestParam(name = "fim", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fim) {
        var dados = lancamentos.historicoIntegral(empresaId, usuarioId(), exercicioId, inicio, fim);
        return resposta(NomesArquivo.intervalo("historico", dados.empresa().razaoSocial(), dados.inicio(), dados.fim(), "pdf"),
                pdf.historico(dados));
    }

    @GetMapping(path = "/diario/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> diario(
            @PathVariable("empresaId") UUID empresaId,
            @PathVariable("exercicioId") UUID exercicioId,
            @RequestParam("inicio") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate inicio,
            @RequestParam("fim") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fim) {
        var dados = diario.emitir(empresaId, usuarioId(), exercicioId, inicio, fim);
        return resposta(NomesArquivo.intervalo("diario", dados.empresa().razaoSocial(), dados.inicio(), dados.fim(), "pdf"),
                pdf.diario(dados));
    }

    @GetMapping(path = "/razao/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> razao(
            @PathVariable("empresaId") UUID empresaId,
            @PathVariable("exercicioId") UUID exercicioId,
            @RequestParam("inicio") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate inicio,
            @RequestParam("fim") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fim,
            @RequestParam(name = "contaId", required = false) UUID contaId) {
        var dados = razao.emitirIdentificado(empresaId, usuarioId(), exercicioId, inicio, fim, contaId);
        return resposta(NomesArquivo.intervalo(documentoRazao(dados), dados.empresa().razaoSocial(), dados.inicio(),
                dados.fim(), "pdf"), pdf.razao(dados));
    }

    @GetMapping(path = "/balancete/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> balancete(
            @PathVariable("empresaId") UUID empresaId,
            @PathVariable("exercicioId") UUID exercicioId,
            @RequestParam("inicio") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate inicio,
            @RequestParam("fim") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fim) {
        var dados = balancete.emitir(empresaId, usuarioId(), exercicioId, inicio, fim);
        return resposta(NomesArquivo.intervalo("balancete", dados.empresa().razaoSocial(), dados.inicio(), dados.fim(), "pdf"),
                pdf.balancete(dados));
    }

    @GetMapping(path = "/bp/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> balanco(
            @PathVariable("empresaId") UUID empresaId,
            @PathVariable("exercicioId") UUID exercicioId,
            @RequestParam("dataBase") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dataBase) {
        var dados = balanco.emitir(empresaId, usuarioId(), exercicioId, dataBase);
        return resposta(NomesArquivo.naData("bp", dados.empresa().razaoSocial(), dados.dataBase(), "pdf"),
                pdf.balanco(dados));
    }

    @GetMapping(path = "/dre/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> dre(
            @PathVariable("empresaId") UUID empresaId,
            @PathVariable("exercicioId") UUID exercicioId,
            @RequestParam("inicio") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate inicio,
            @RequestParam("fim") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fim) {
        var dados = dre.emitir(empresaId, usuarioId(), exercicioId, inicio, fim);
        return resposta(NomesArquivo.intervalo("dre", dados.empresa().razaoSocial(), dados.inicio(), dados.fim(), "pdf"),
                pdf.dre(dados));
    }

    /** Razão de uma conta leva o código da conta (não o identificador interno); sem conta, é o Razão integral. */
    static String documentoRazao(br.com.sysfati.application.contabil.dto.LivroRazaoIdentificado dados) {
        if (dados.integral() || dados.contas().size() != 1) {
            return "razao-integral";
        }
        return "razao-" + NomesArquivo.trecho(dados.contas().getFirst().conta().codigo());
    }

    private static ResponseEntity<byte[]> resposta(String nome, byte[] documento) {
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .contentLength(documento.length)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(nome).build().toString())
                .body(documento);
    }
}
