package br.com.sysfati.demo;

import br.com.sysfati.application.contabil.dto.EmpresaCadastrada;
import br.com.sysfati.application.contabil.dto.OperacaoEstoque;
import br.com.sysfati.application.contabil.service.ConfirmacaoCompletaService;
import br.com.sysfati.application.contabil.service.ConfirmacaoCompletaService.Dados;
import br.com.sysfati.application.contabil.service.ConfirmacaoCompletaService.Linha;
import br.com.sysfati.application.contabil.service.EmpresaService;
import br.com.sysfati.application.contabil.service.EstoqueService;
import br.com.sysfati.domain.contabil.enums.TipoPartida;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * Escrituração fictícia de cada conta de demonstração. Tudo passa pelos serviços do sistema (mesmas regras,
 * partidas dobradas, numeração e auditoria): nada é inserido diretamente nas tabelas contábeis. A empresa não
 * tem CNPJ e os nomes são genéricos.
 * <p>
 * Resultado esperado (exemplo PEPS do manual): capital 10.000,00; compras 10 × 10,00 e 10 × 12,00; venda de
 * 12 × 20,00 (receita 240,00, CMV 124,00); frete 30,00; estoque final 8 unidades, R$ 96,00.
 */
@Component
@Profile("demo")
public class DadosFicticios {

    static final String RAZAO_SOCIAL = "Comércio Exemplo Ltda (fictícia)";
    private static final String CAIXA = "1.1.01.001";
    private static final String CAPITAL = "3.1.001";
    private static final String FRETES = "6.1.004";

    private final EmpresaService empresas;
    private final ConfirmacaoCompletaService lancamentos;
    private final EstoqueService estoque;
    private final JdbcTemplate jdbc;

    DadosFicticios(EmpresaService empresas, ConfirmacaoCompletaService lancamentos, EstoqueService estoque,
                   JdbcTemplate jdbc) {
        this.empresas = empresas;
        this.lancamentos = lancamentos;
        this.estoque = estoque;
        this.jdbc = jdbc;
    }

    /** Executa dentro da transação que cria a conta: se algo falhar, nem a conta nem os dados permanecem. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID preparar(UUID usuarioId, LocalDate hoje) {
        YearMonth mes = YearMonth.from(hoje);
        LocalDate data = mes.atDay(1);
        EmpresaCadastrada empresa = empresas.cadastrar(usuarioId,
                new EmpresaCadastrada.Dados(RAZAO_SOCIAL, "Loja Exemplo", null), mes);
        UUID empresaId = empresa.id();
        UUID exercicio = jdbc.queryForObject(
                "select id from exercicio_contabil where empresa_id = ? and ano = ?", UUID.class,
                empresaId, mes.getYear());
        UUID periodo = jdbc.queryForObject(
                "select id from periodo_contabil where empresa_id = ? and ano = ? and mes = ?", UUID.class,
                empresaId, mes.getYear(), mes.getMonthValue());
        UUID caixa = conta(empresaId, CAIXA);

        lancamentos.confirmar(empresaId, usuarioId, UUID.randomUUID(), new Dados(data,
                "Integralização de capital pelos sócios (fictício)", List.of(
                new Linha(caixa, TipoPartida.DEBITO, valor("10000.00"), null),
                new Linha(conta(empresaId, CAPITAL), TipoPartida.CREDITO, valor("10000.00"), null))));

        UUID produto = estoque.cadastrarProduto(empresaId, usuarioId, "MERC-001",
                "Caneta esferográfica azul (fictícia)", "UN").id();
        estoque.registrarCompra(new OperacaoEstoque(empresaId, usuarioId, exercicio, periodo, produto, data,
                valor("10"), valor("10.00"), "Compra à vista, lote 1 (fictício)", caixa));
        estoque.registrarCompra(new OperacaoEstoque(empresaId, usuarioId, exercicio, periodo, produto, data,
                valor("10"), valor("12.00"), "Compra à vista, lote 2 (fictício)", caixa));
        estoque.registrarVenda(new OperacaoEstoque(empresaId, usuarioId, exercicio, periodo, produto, data,
                valor("12"), valor("20.00"), "Venda à vista (fictícia)", caixa));

        lancamentos.confirmar(empresaId, usuarioId, UUID.randomUUID(), new Dados(data,
                "Frete sobre vendas pago em dinheiro (fictício)", List.of(
                new Linha(conta(empresaId, FRETES), TipoPartida.DEBITO, valor("30.00"), null),
                new Linha(caixa, TipoPartida.CREDITO, valor("30.00"), null))));
        return empresaId;
    }

    private UUID conta(UUID empresaId, String codigo) {
        return jdbc.queryForObject("""
                select c.id from conta_contabil c join plano_contas p on p.id = c.plano_contas_id
                where p.empresa_id = ? and c.codigo = ?
                """, UUID.class, empresaId, codigo);
    }

    private static BigDecimal valor(String texto) {
        return new BigDecimal(texto);
    }
}
