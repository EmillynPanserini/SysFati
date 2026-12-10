package br.com.sysfati.application.contabil.service;

import br.com.sysfati.application.contabil.dto.*;
import br.com.sysfati.domain.contabil.ErroContabil.RegraViolada;
import br.com.sysfati.domain.contabil.enums.*;
import br.com.sysfati.domain.contabil.repository.LancamentoContabilRepository;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * DFC * Método Direto, derivada do Diário e do Balancete (leitura em {@code REPEATABLE_READ}, para que fluxos e
 * saldos de caixa venham do mesmo instante).
 *
 * <p><b>Caixa e equivalentes</b> são as contas do plano com {@code ClassificacaoDFC.CAIXA}; só participam
 * lançamentos que tocam alguma delas. Fatos sem partida de caixa não geram fluxo, e transferências entre contas de
 * caixa têm variação líquida zero e não aparecem como fluxo. A variação de cada lançamento é a soma assinada das
 * suas partidas de caixa (débito entra, crédito sai) — aqui o sinal é de <i>fluxo</i>, não de natureza de conta.
 *
 * <p><b>Atividades.</b> Para cada lançamento, usa-se a classificação explícita ({@link #classificar}, em
 * {@code classificacao_fluxo_caixa}) quando existe; senão, deriva-se das contrapartidas não-caixa conforme a
 * classificação DFC da conta. Em partida composta com contrapartidas de atividades diferentes, a derivação só vale
 * se todas as parcelas têm o mesmo sentido do fluxo de caixa; caso contrário (ou se a soma não fechar com a
 * variação) o lançamento vai para {@code pendentes}, sem ser chutado, e a demonstração não é considerada
 * conciliada. A classificação explícita precisa reconciliar com as entradas e saídas reais de caixa.
 *
 * <p><b>Estornos.</b> Um estorno sem classificação própria herda a do original com sinal invertido, de modo que
 * original e estorno se anulam no período em que ambos aparecem.
 *
 * <p><b>Abertura.</b> O caixa trazido pelo Balancete Inicial não é atividade: aparece em linha própria de abertura.
 *
 * <p><b>Conciliação.</b> {@code conciliado} = sem pendências e saldo anterior + abertura + variação líquida =
 * saldo final de caixa do Balancete.
 */
@Service
@RequiredArgsConstructor
public class DfcService {
    private final LivroDiarioService diario;
    private final BalanceteService balancete;
    private final PlanoContasService planos;
    private final LancamentoContabilRepository lancamentos;
    private final ConsultaContabil acesso;
    private final AuditoriaCadastroContabil auditoria;
    private final JdbcTemplate jdbc;
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    public record Alocacao(BigDecimal operacional, BigDecimal investimento, BigDecimal financiamento) {
        Map<ClassificacaoDFC, BigDecimal> mapa() { return Map.of(ClassificacaoDFC.OPERACIONAL, operacional, ClassificacaoDFC.INVESTIMENTO, investimento, ClassificacaoDFC.FINANCIAMENTO, financiamento); }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Dfc emitir(UUID empresa, UUID usuario, UUID exercicio, LocalDate inicio, LocalDate fim) {
        var livro = diario.emitir(empresa, usuario, exercicio, inicio, fim);
        var plano = planos.consultar(empresa, usuario).contas().stream().collect(Collectors.toMap(PlanoContabil.Conta::id, PlanoContabil.Conta::classificacaoDFC));
        var saldos = balancete.emitir(empresa, usuario, exercicio, inicio, fim);
        BigDecimal anterior = ZERO, finalCaixa = ZERO, abertura = ZERO;
        for (var linha : saldos.linhas()) if (linha.conta().tipo() == TipoConta.ANALITICA && plano.get(linha.conta().id()) == ClassificacaoDFC.CAIXA) {
            anterior = anterior.add(linha.saldos().saldoAnterior().valor());
            finalCaixa = finalCaixa.add(linha.saldos().saldoFinal().valor());
        }
        List<Dfc.Fluxo> fluxos = new ArrayList<>();
        List<Dfc.Pendente> pendentes = new ArrayList<>();
        for (var l : livro.lancamentos()) {
            var caixa = l.partidas().stream().filter(p -> plano.get(p.contaId()) == ClassificacaoDFC.CAIXA).toList();
            if (caixa.isEmpty()) continue;
            BigDecimal variacao = caixa.stream().map(DfcService::sinal).reduce(ZERO, BigDecimal::add);
            var origem = l.original() == null ? l.origem() : lancamentos.findByIdAndEmpresaId(l.original().id(), empresa).orElseThrow().getOrigem();
            if (origem == OrigemLancamento.ABERTURA) { abertura = abertura.add(variacao); continue; }
            Map<ClassificacaoDFC, BigDecimal> distribuicao = alocacao(l.referencia().id());
            if (distribuicao.isEmpty() && l.original() != null) {
                alocacao(l.original().id()).forEach((key, value) -> distribuicao.put(key, value.negate()));
            }
            boolean explicita = !distribuicao.isEmpty();
            if (!explicita) {
                for (var p : l.partidas()) if (plano.get(p.contaId()) != ClassificacaoDFC.CAIXA)
                    distribuicao.merge(plano.get(p.contaId()), sinal(p).negate(), BigDecimal::add);
            }
            distribuicao.values().removeIf(v -> v.signum() == 0);
            boolean ambigua = !explicita && distribuicao.values().stream().anyMatch(v -> v.signum() != variacao.signum());
            BigDecimal soma = distribuicao.values().stream().reduce(ZERO, BigDecimal::add);
            if (ambigua || soma.compareTo(variacao) != 0) {
                pendentes.add(new Dfc.Pendente(l.referencia().id(), l.referencia().numero(), l.historico(), variacao));
            } else {
                distribuicao.forEach((atividade, valor) -> fluxos.add(new Dfc.Fluxo(l.referencia().id(), l.referencia().numero(), l.data(), l.historico(), atividade, valor)));
            }
        }
        BigDecimal operacional = total(fluxos, ClassificacaoDFC.OPERACIONAL), investimento = total(fluxos, ClassificacaoDFC.INVESTIMENTO), financiamento = total(fluxos, ClassificacaoDFC.FINANCIAMENTO);
        BigDecimal variacao = operacional.add(investimento).add(financiamento);
        return new Dfc(livro.empresa(), livro.exercicio(), inicio, fim, anterior, abertura, finalCaixa, fluxos, pendentes,
                operacional, investimento, financiamento, variacao, pendentes.isEmpty() && anterior.add(abertura).add(variacao).compareTo(finalCaixa) == 0);
    }

    private static BigDecimal sinal(LivroDiario.Partida p) { return p.tipo() == TipoPartida.DEBITO ? p.valor() : p.valor().negate(); }
    private static BigDecimal total(List<Dfc.Fluxo> fluxos, ClassificacaoDFC atividade) { return fluxos.stream().filter(f -> f.atividade() == atividade).map(Dfc.Fluxo::valor).reduce(ZERO, BigDecimal::add); }
    private Map<ClassificacaoDFC, BigDecimal> alocacao(UUID id) {
        var result = new EnumMap<ClassificacaoDFC, BigDecimal>(ClassificacaoDFC.class);
        jdbc.query("select operacional, investimento, financiamento from classificacao_fluxo_caixa where lancamento_id=?", rs -> {
            result.put(ClassificacaoDFC.OPERACIONAL, rs.getBigDecimal(1)); result.put(ClassificacaoDFC.INVESTIMENTO, rs.getBigDecimal(2)); result.put(ClassificacaoDFC.FINANCIAMENTO, rs.getBigDecimal(3));
        }, id);
        return result;
    }

    @Transactional
    public void classificar(UUID empresa, UUID usuario, UUID id, Alocacao valores) {
        acesso.validarEmpresaAtiva(acesso.bloquearEmpresa(empresa, usuario, LockModeType.PESSIMISTIC_WRITE));
        var l = lancamentos.findByIdAndEmpresaId(id, empresa).orElseThrow(() -> new RegraViolada("Lançamento indisponível."));
        if (l.getStatus() == StatusLancamento.RASCUNHO || l.getOrigem() == OrigemLancamento.ABERTURA) throw new RegraViolada("Classifique somente fluxos escriturados.");
        if (valores == null || valores.operacional() == null || valores.investimento() == null || valores.financiamento() == null) throw new RegraViolada("Informe os três valores.");
        var mapa = valores.mapa();
        if (mapa.values().stream().anyMatch(v -> v.scale() > 2 || v.precision() - v.scale() > 36)) throw new RegraViolada("Valores devem ter até duas casas decimais e 36 dígitos inteiros.");
        var plano = planos.consultar(empresa, usuario).contas().stream().filter(c -> c.classificacaoDFC() == ClassificacaoDFC.CAIXA).map(PlanoContabil.Conta::id).collect(Collectors.toSet());
        var registro = diario.emitir(empresa, usuario, l.getExercicioId(), l.getData(), l.getData()).lancamentos().stream().filter(item -> item.referencia().id().equals(id)).findFirst().orElseThrow();
        BigDecimal debitos = ZERO, creditos = ZERO;
        for (var p : registro.partidas()) if (plano.contains(p.contaId())) { if (p.tipo() == TipoPartida.DEBITO) debitos = debitos.add(p.valor()); else creditos = creditos.add(p.valor()); }
        BigDecimal entradas = mapa.values().stream().filter(v -> v.signum() > 0).reduce(ZERO, BigDecimal::add);
        BigDecimal saidas = mapa.values().stream().filter(v -> v.signum() < 0).reduce(ZERO, BigDecimal::add).negate();
        if (entradas.compareTo(debitos) > 0 || saidas.compareTo(creditos) > 0 || entradas.subtract(saidas).compareTo(debitos.subtract(creditos)) != 0)
            throw new RegraViolada("A classificação deve reconciliar com as entradas e saídas reais de caixa do lançamento.");
        var anterior = alocacao(id);
        jdbc.update("insert into classificacao_fluxo_caixa(lancamento_id,operacional,investimento,financiamento) values (?,?,?,?) on conflict(lancamento_id) do update set operacional=excluded.operacional, investimento=excluded.investimento, financiamento=excluded.financiamento", id, valores.operacional(), valores.investimento(), valores.financiamento());
        auditoria.registrar(empresa, usuario, "lancamento_contabil", id, "CLASSIFICAR_DFC", anterior, valores);
    }
}
