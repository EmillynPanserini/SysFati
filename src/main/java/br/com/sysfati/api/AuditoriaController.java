package br.com.sysfati.api;

import br.com.sysfati.application.contabil.dto.EventoAuditoria;
import br.com.sysfati.application.contabil.dto.Pagina;
import br.com.sysfati.application.contabil.service.AuditoriaConsultaService;
import java.time.OffsetDateTime;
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
@RequestMapping(ApiContabil.BASE)
@RequiredArgsConstructor
class AuditoriaController {

    private final AuditoriaConsultaService auditoria;

    @GetMapping("/empresas/{empresaId}/auditoria")
    EventoAuditoria.Pagina empresa(
            @PathVariable("empresaId") UUID empresaId,
            @RequestParam(name = "inicio", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime inicio,
            @RequestParam(name = "fim", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime fim,
            @RequestParam(name = "acao", required = false) String acao,
            @RequestParam(name = "entidade", required = false) String entidade,
            @RequestParam(name = "entidadeId", required = false) UUID entidadeId,
            @RequestParam(name = "pagina", defaultValue = "0") int pagina,
            @RequestParam(name = "tamanho", defaultValue = "50") int tamanho) {
        return auditoria.consultarEmpresa(empresaId, usuarioId(),
                new EventoAuditoria.Filtro(inicio, fim, acao, entidade, entidadeId), pagina, tamanho);
    }

    @GetMapping("/auditoria/pessoal")
    EventoAuditoria.Pagina pessoal(
            @RequestParam(name = "empresaId", required = false) UUID empresaId,
            @RequestParam(name = "inicio", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime inicio,
            @RequestParam(name = "fim", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime fim,
            @RequestParam(name = "acao", required = false) String acao,
            @RequestParam(name = "entidade", required = false) String entidade,
            @RequestParam(name = "entidadeId", required = false) UUID entidadeId,
            @RequestParam(name = "pagina", defaultValue = "0") int pagina,
            @RequestParam(name = "tamanho", defaultValue = "50") int tamanho) {
        return auditoria.consultarHistoricoPessoal(usuarioId(), empresaId,
                new EventoAuditoria.Filtro(inicio, fim, acao, entidade, entidadeId), pagina, tamanho);
    }
}
