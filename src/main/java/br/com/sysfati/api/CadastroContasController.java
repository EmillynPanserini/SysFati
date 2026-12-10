package br.com.sysfati.api;

import br.com.sysfati.application.contabil.service.CadastroContasService;
import br.com.sysfati.application.contabil.service.CadastroContasService.Cadastro;
import br.com.sysfati.application.contabil.service.PlanoContasService;
import br.com.sysfati.domain.contabil.ErroContabil.RegraViolada;
import br.com.sysfati.infrastructure.excel.PlanilhaExcel;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static br.com.sysfati.api.ApiContabil.usuarioId;

@RestController
@RequestMapping(ApiContabil.BASE + "/empresas/{empresaId}/plano-contas")
@RequiredArgsConstructor
class CadastroContasController {
    private final CadastroContasService cadastros;
    private final PlanoContasService planos;
    private final br.com.sysfati.application.contabil.service.EmpresaService empresas;
    private static final List<String> CABECALHO = List.of("codigo", "descricao", "referencia", "ativa");

    @PostMapping("/contas")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    void salvar(@PathVariable UUID empresaId, @RequestBody Cadastro cadastro) {
        cadastros.salvar(empresaId, usuarioId(), List.of(cadastro));
    }

    @GetMapping("/excel")
    Map<String, String> exportar(@PathVariable UUID empresaId) {
        var plano = planos.consultar(empresaId, usuarioId());
        List<List<String>> linhas = new ArrayList<>();
        linhas.add(CABECALHO);
        plano.contas().forEach(c -> linhas.add(List.of(c.codigo(), c.descricao(), c.codigo(), Boolean.toString(c.ativa()))));
        String empresa = empresas.consultar(empresaId, usuarioId()).razaoSocial();
        return Map.of("arquivo", PlanilhaExcel.escrever("Plano de Contas", linhas),
                "nome", NomesArquivo.semRecorte("plano-contas", empresa, "xlsx"));
    }

    record Importacao(String arquivo) {}

    @PostMapping("/importacao")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    void importar(@PathVariable UUID empresaId, @RequestBody Importacao dados) {
        planos.consultar(empresaId, usuarioId());
        var linhas = PlanilhaExcel.ler(dados.arquivo(), CABECALHO);
        List<Cadastro> entradas = new ArrayList<>();
        for (var linha : linhas) {
            if (!Set.of("true", "false").contains(linha.get(3))) throw new RegraViolada("Ativa deve ser true ou false.");
            entradas.add(new Cadastro(linha.get(0), linha.get(1), linha.get(2), Boolean.parseBoolean(linha.get(3))));
        }
        cadastros.salvar(empresaId, usuarioId(), entradas);
    }
}
