package br.com.sysfati.api;

import br.com.sysfati.application.contabil.dto.OperacaoEstoque;
import br.com.sysfati.application.contabil.dto.OperacaoEstoqueConfirmada;
import br.com.sysfati.application.contabil.dto.ReversaoOperacional;
import br.com.sysfati.application.contabil.dto.SaldoInicialEstoque.Lote;
import br.com.sysfati.application.contabil.dto.SaldoInicialEstoque;
import br.com.sysfati.application.contabil.service.EstoqueService.Ficha;
import br.com.sysfati.application.contabil.service.EstoqueService.Produto;
import br.com.sysfati.application.contabil.service.EstoqueService;
import br.com.sysfati.domain.contabil.repository.MovimentoEstoqueRepository.Movimento;
import br.com.sysfati.domain.contabil.repository.MovimentoEstoqueRepository.Saldo;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

import static br.com.sysfati.api.ApiContabil.usuarioId;

@RestController
@RequestMapping(ApiContabil.BASE + "/empresas/{empresaId}/estoque")
@RequiredArgsConstructor
class EstoqueController {

    private final EstoqueService estoque;

    @GetMapping("/posicao")
    List<EstoqueService.Posicao> posicao(@PathVariable UUID empresaId) {
        return estoque.consultarPosicao(empresaId, usuarioId());
    }

    @GetMapping("/produtos/{produtoId}/saidas/{saidaId}/alocacoes")
    List<br.com.sysfati.domain.contabil.repository.MovimentoEstoqueRepository.Alocacao> alocacoes(
            @PathVariable UUID empresaId, @PathVariable UUID produtoId, @PathVariable UUID saidaId) {
        return estoque.consultarAlocacoes(empresaId, usuarioId(), produtoId, saidaId);
    }

    @GetMapping("/produtos")
    List<Produto> listarProdutos(@PathVariable("empresaId") UUID empresaId) {
        return estoque.listarProdutos(empresaId, usuarioId());
    }

    @PostMapping("/produtos")
    ResponseEntity<Produto> cadastrarProduto(
            @PathVariable("empresaId") UUID empresaId,
            @Valid @RequestBody NovoProduto dados) {
        var resultado = estoque.cadastrarProduto(empresaId, usuarioId(), dados.codigo(), dados.descricao(), dados.unidade());
        return ResponseEntity.created(UriComponentsBuilder.fromPath(ApiContabil.BASE + "/empresas/{empresaId}/estoque/produtos/{id}")
                .buildAndExpand(empresaId, resultado.id()).toUri()).body(resultado);
    }

    @PatchMapping("/produtos/{produtoId}")
    Produto alterarProduto(
            @PathVariable("empresaId") UUID empresaId,
            @PathVariable("produtoId") UUID produtoId,
            @Valid @RequestBody Atividade dados) {
        return estoque.alterarAtividade(empresaId, usuarioId(), produtoId, dados.ativo());
    }

    @GetMapping("/produtos/{produtoId}")
    FichaProduto consultarProduto(
            @PathVariable("empresaId") UUID empresaId,
            @PathVariable("produtoId") UUID produtoId) {
        return FichaProduto.de(estoque.consultar(empresaId, usuarioId(), produtoId));
    }

    @PostMapping("/compras")
    @ResponseStatus(HttpStatus.CREATED)
    OperacaoEstoqueConfirmada registrarCompra(
            @PathVariable("empresaId") UUID empresaId,
            @Valid @RequestBody Operacao dados) {
        return estoque.registrarCompra(dados.comando(empresaId, usuarioId()));
    }

    @PostMapping("/vendas")
    @ResponseStatus(HttpStatus.CREATED)
    OperacaoEstoqueConfirmada registrarVenda(
            @PathVariable("empresaId") UUID empresaId,
            @Valid @RequestBody Operacao dados) {
        return estoque.registrarVenda(dados.comando(empresaId, usuarioId()));
    }

    @PostMapping("/saldos-iniciais")
    @ResponseStatus(HttpStatus.CREATED)
    List<Movimento> importar(@PathVariable("empresaId") UUID empresaId, @Valid @RequestBody Importacao dados) {
        return estoque.importarSaldoInicial(new SaldoInicialEstoque(empresaId, usuarioId(), dados.aberturaId(),
                dados.lotes().stream().map(LoteEntrada::comando).toList()));
    }

    @PostMapping("/movimentos/{movimentoId}/estornos")
    @ResponseStatus(HttpStatus.CREATED)
    ReversaoOperacional estornar(
            @PathVariable("empresaId") UUID empresaId,
            @PathVariable("movimentoId") UUID movimentoId,
            @Valid @RequestBody ReversaoEntrada dados) {
        return estoque.estornarMovimento(empresaId, usuarioId(), movimentoId, dados.periodoDestinoId(),
                dados.data(), dados.historico());
    }

    record NovoProduto(@NotBlank String codigo, @NotBlank String descricao, @NotBlank String unidade)
            implements EntradaApi {}

    record Atividade(@NotNull Boolean ativo) implements EntradaApi {}

    record Operacao(@NotNull UUID exercicioId, @NotNull UUID periodoId, @NotNull UUID produtoId,
                    @NotNull LocalDate data, @NotNull @Positive BigDecimal quantidade,
                    @NotNull @Positive BigDecimal valorUnitario, @NotBlank @Pattern(regexp = TEXTO_SEM_NUL) String historico,
                    @NotNull UUID contrapartidaId) implements EntradaApi {
        OperacaoEstoque comando(UUID empresaId, UUID usuarioId) {
            return new OperacaoEstoque(empresaId, usuarioId, exercicioId, periodoId, produtoId, data,
                    quantidade, valorUnitario, historico, contrapartidaId);
        }
    }

    record Importacao(@NotNull UUID aberturaId, @NotEmpty List<@NotNull @Valid LoteEntrada> lotes)
            implements EntradaApi {}

    record LoteEntrada(@NotNull UUID produtoId, @NotNull @Positive BigDecimal quantidade,
                       @NotNull @Positive BigDecimal custoUnitario) {
        Lote comando() {
            return new Lote(produtoId, quantidade, custoUnitario);
        }
    }

    record FichaProduto(Produto produto, Saldo saldo, List<br.com.sysfati.domain.contabil.repository.MovimentoEstoqueRepository.Lote> lotes, List<Movimento> movimentos,
                        List<ReversaoOperacional> reversoes) {
        static FichaProduto de(Ficha ficha) {
            return new FichaProduto(ficha.produto(), ficha.saldo(), ficha.lotes(), ficha.movimentos(), ficha.reversoes());
        }
    }
}
