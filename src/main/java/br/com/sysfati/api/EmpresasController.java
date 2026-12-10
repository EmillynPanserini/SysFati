package br.com.sysfati.api;

import br.com.sysfati.application.contabil.dto.EmpresaCadastrada;
import br.com.sysfati.application.contabil.dto.Pagina;
import br.com.sysfati.application.contabil.service.EmpresaService;
import com.fasterxml.jackson.annotation.JsonSetter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.Valid;
import java.time.YearMonth;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

import static br.com.sysfati.api.ApiContabil.usuarioId;

@RestController
@RequestMapping(ApiContabil.BASE + "/empresas")
@RequiredArgsConstructor
class EmpresasController {

    private final EmpresaService empresas;

    @GetMapping
    Pagina<EmpresaCadastrada> listar(
            @RequestParam(name = "pagina", defaultValue = "0") int pagina,
            @RequestParam(name = "tamanho", defaultValue = "50") int tamanho) {
        return empresas.listar(usuarioId(), Paginacao.de(pagina, tamanho));
    }

    @PostMapping
    ResponseEntity<EmpresaCadastrada> cadastrar(@Valid @RequestBody Cadastro dados) {
        var resultado = empresas.cadastrar(usuarioId(), dados.cadastro(), dados.inicioEscrituracao());
        return ResponseEntity.created(UriComponentsBuilder.fromPath(ApiContabil.BASE + "/empresas/{id}")
                .buildAndExpand(resultado.id()).toUri()).body(resultado);
    }

    @GetMapping("/{empresaId}")
    EmpresaCadastrada consultar(@PathVariable("empresaId") UUID empresaId) {
        return empresas.consultar(empresaId, usuarioId());
    }

    @PatchMapping("/{empresaId}")
    EmpresaCadastrada atualizar(@PathVariable("empresaId") UUID empresaId, @Valid @RequestBody Edicao dados) {
        return empresas.atualizarParcialmente(empresaId, usuarioId(), dados.alteracoes());
    }

    @PostMapping("/{empresaId}/arquivamento")
    EmpresaCadastrada arquivar(@PathVariable("empresaId") UUID empresaId, @Valid @RequestBody Arquivamento dados) {
        return empresas.arquivar(empresaId, usuarioId(), dados.motivo());
    }

    @PostMapping("/{empresaId}/reativacao")
    EmpresaCadastrada reativar(@PathVariable("empresaId") UUID empresaId) {
        return empresas.reativar(empresaId, usuarioId());
    }

    record Cadastro(@NotBlank String razaoSocial, String nomeFantasia, String cnpj,
                    @NotNull YearMonth inicioEscrituracao) implements EntradaApi {
        EmpresaCadastrada.Dados cadastro() {
            return new EmpresaCadastrada.Dados(razaoSocial, nomeFantasia, cnpj);
        }
    }

    static final class Edicao implements EntradaApi {

        private String razaoSocial;
        private String nomeFantasia;
        private String cnpj;
        private boolean alterarRazaoSocial;
        private boolean alterarNomeFantasia;
        private boolean alterarCnpj;

        @JsonSetter
        void setRazaoSocial(String razaoSocial) {
            this.razaoSocial = razaoSocial;
            alterarRazaoSocial = true;
        }

        @JsonSetter
        void setNomeFantasia(String nomeFantasia) {
            this.nomeFantasia = nomeFantasia;
            alterarNomeFantasia = true;
        }

        @JsonSetter
        void setCnpj(String cnpj) {
            this.cnpj = cnpj;
            alterarCnpj = true;
        }

        EmpresaCadastrada.Alteracoes alteracoes() {
            return new EmpresaCadastrada.Alteracoes(new EmpresaCadastrada.Dados(razaoSocial, nomeFantasia, cnpj),
                    alterarRazaoSocial, alterarNomeFantasia, alterarCnpj);
        }
    }

    record Arquivamento(@NotBlank String motivo) implements EntradaApi {}
}
