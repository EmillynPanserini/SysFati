package br.com.sysfati.api;

import br.com.sysfati.application.contabil.dto.Balancete;
import br.com.sysfati.application.contabil.dto.BalancoPatrimonial;
import br.com.sysfati.application.contabil.dto.Dre;
import br.com.sysfati.application.contabil.dto.LivroDiario;
import br.com.sysfati.application.contabil.service.BalanceteService;
import br.com.sysfati.application.contabil.service.BalancoPatrimonialService;
import br.com.sysfati.application.contabil.service.DreService;
import br.com.sysfati.application.contabil.service.LivroDiarioService;
import br.com.sysfati.application.contabil.service.LivroRazaoService;
import java.time.LocalDate;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static br.com.sysfati.api.ApiContabil.usuarioId;

@RestController
@RequestMapping(ApiContabil.BASE + "/empresas/{empresaId}/exercicios/{exercicioId}/relatorios")
@RequiredArgsConstructor
class RelatoriosController {

    private final LivroDiarioService diario;
    private final LivroRazaoService razao;
    private final BalanceteService balancete;
    private final BalancoPatrimonialService balanco;
    private final DreService dre;
    private final br.com.sysfati.application.contabil.service.DfcService dfc;

    @GetMapping("/dfc")
    br.com.sysfati.application.contabil.dto.Dfc emitirDfc(@PathVariable UUID empresaId, @PathVariable UUID exercicioId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate inicio,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fim) {
        return dfc.emitir(empresaId, usuarioId(), exercicioId, inicio, fim);
    }

    @GetMapping("/diario")
    LivroDiario emitirDiario(
            @PathVariable("empresaId") UUID empresaId,
            @PathVariable("exercicioId") UUID exercicioId,
            @RequestParam("inicio") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate inicio,
            @RequestParam("fim") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fim) {
        return diario.emitir(empresaId, usuarioId(), exercicioId, inicio, fim);
    }

    @GetMapping("/balancete")
    Balancete emitirBalancete(
            @PathVariable("empresaId") UUID empresaId,
            @PathVariable("exercicioId") UUID exercicioId,
            @RequestParam("inicio") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate inicio,
            @RequestParam("fim") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fim) {
        return balancete.emitir(empresaId, usuarioId(), exercicioId, inicio, fim);
    }

    @GetMapping("/dre")
    Dre emitirDre(
            @PathVariable("empresaId") UUID empresaId,
            @PathVariable("exercicioId") UUID exercicioId,
            @RequestParam("inicio") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate inicio,
            @RequestParam("fim") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fim) {
        return dre.emitir(empresaId, usuarioId(), exercicioId, inicio, fim);
    }

    @GetMapping("/razao")
    Record emitirRazao(
            @PathVariable("empresaId") UUID empresaId,
            @PathVariable("exercicioId") UUID exercicioId,
            @RequestParam("inicio") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate inicio,
            @RequestParam("fim") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fim,
            @RequestParam(name = "contaId", required = false) UUID contaId) {
        return contaId == null
                ? razao.emitirIntegral(empresaId, usuarioId(), exercicioId, inicio, fim)
                : razao.emitir(empresaId, usuarioId(), exercicioId, contaId, inicio, fim);
    }

    @GetMapping("/bp")
    BalancoPatrimonial emitirBalanco(
            @PathVariable("empresaId") UUID empresaId,
            @PathVariable("exercicioId") UUID exercicioId,
            @RequestParam("dataBase") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dataBase) {
        return balanco.emitir(empresaId, usuarioId(), exercicioId, dataBase);
    }
}
