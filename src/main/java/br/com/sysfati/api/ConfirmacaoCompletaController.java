package br.com.sysfati.api;

import br.com.sysfati.application.contabil.dto.LancamentoConsultado.Resumo;
import br.com.sysfati.application.contabil.service.ConfirmacaoCompletaService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping(ApiContabil.BASE + "/empresas/{empresaId}/operacoes-lancamento/{operacaoId}")
class ConfirmacaoCompletaController {
    private final ConfirmacaoCompletaService service;
    @PostMapping
    Resumo confirmar(@PathVariable UUID empresaId, @PathVariable UUID operacaoId,
                     @Valid @RequestBody ConfirmacaoCompletaService.Dados dados) {
        return service.confirmar(empresaId, ApiContabil.usuarioId(), operacaoId, dados);
    }
    @GetMapping
    Resumo consultar(@PathVariable UUID empresaId, @PathVariable UUID operacaoId) {
        return service.consultar(empresaId, ApiContabil.usuarioId(), operacaoId);
    }
}
