package br.com.sysfati.application.contabil.service;

import br.com.sysfati.application.contabil.dto.LivroDiario;
import br.com.sysfati.application.contabil.dto.LivroRazao;
import br.com.sysfati.application.contabil.dto.LivroRazaoIdentificado;
import br.com.sysfati.application.contabil.dto.LivroRazaoIntegral;
import br.com.sysfati.domain.contabil.ApuracaoSaldos;
import br.com.sysfati.domain.contabil.enums.TipoConta;
import br.com.sysfati.domain.contabil.ErroContabil.RecursoIndisponivel;
import br.com.sysfati.domain.contabil.ErroContabil.RegraViolada;
import br.com.sysfati.domain.contabil.repository.ContaContabilRepository.DadosConta;
import br.com.sysfati.domain.contabil.repository.ContaContabilRepository;
import br.com.sysfati.domain.contabil.repository.PartidaContabilRepository.MovimentoEscriturado;
import br.com.sysfati.domain.contabil.repository.PartidaContabilRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Livro Razão por conta analítica: consulta sobre as mesmas partidas do Diário (não há lançamento pelo Razão).
 *
 * <p>Saldo anterior = partidas escrituradas do início do exercício até o dia anterior ao período; em seguida,
 * cada movimento do período atualiza o saldo acumulado e o último é o saldo final, sempre com natureza D/C (ver
 * {@link br.com.sysfati.domain.contabil.ApuracaoSaldos}). Originais estornados e seus estornos entram nos
 * períodos em que foram escriturados; rascunhos nunca entram. A emissão integral omite contas sem movimento e
 * com saldo anterior zero (filtro de exibição: não altera saldos). Leitura em {@code REPEATABLE_READ} para
 * que saldo anterior e movimentos venham do mesmo instante.
 */
@Service
@RequiredArgsConstructor
public class LivroRazaoService {

    private final ConsultaContabil consulta;
    private final ContaContabilRepository contas;
    private final PartidaContabilRepository partidas;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public LivroRazaoIdentificado emitirIdentificado(UUID empresaId, UUID usuarioId, UUID exercicioId,
                                                    LocalDate inicio, LocalDate fim, UUID contaId) {
        var livros = contaId == null ? emitirIntegral(empresaId, usuarioId, exercicioId, inicio, fim).contas()
                : List.of(emitir(empresaId, usuarioId, exercicioId, contaId, inicio, fim));
        var empresa = consulta.empresaDoUsuario(empresaId, usuarioId);
        var exercicio = consulta.exercicioDaEmpresa(empresaId, exercicioId);
        return new LivroRazaoIdentificado(new LivroDiario.Empresa(empresaId, empresa.getRazaoSocial(), empresa.getCnpj()),
                new LivroDiario.Exercicio(exercicioId, exercicio.getAno(), exercicio.getDataInicio(), exercicio.getDataFim()),
                inicio, fim, livros, contaId == null);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public LivroRazao emitir(UUID empresaId, UUID usuarioId, UUID exercicioId, UUID contaId,
                             LocalDate inicio, LocalDate fim) {
        ConsultaContabil.Contexto contexto = consulta.validarHistorico(empresaId, usuarioId, exercicioId, inicio, fim);
        if (contaId == null) {
            throw new RegraViolada("Uma conta analítica deve ser informada.");
        }
        DadosConta conta = contas.buscarDadosDaConta(empresaId, contaId)
                .orElseThrow(() -> new RecursoIndisponivel("Conta não encontrada no plano da empresa."));
        if (conta.getTipo() != TipoConta.ANALITICA) {
            throw new RegraViolada("O Livro Razão exige uma conta analítica.");
        }

        List<MovimentoEscriturado> escriturados = partidas.buscarMovimentosEscriturados(
                empresaId, exercicioId, contexto.exercicio().getDataInicio(), fim, contaId);
        return montar(empresaId, exercicioId, inicio, fim, contaId, conta, escriturados, new ApuracaoSaldos(inicio));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public LivroRazaoIntegral emitirIntegral(UUID empresaId, UUID usuarioId, UUID exercicioId,
                                            LocalDate inicio, LocalDate fim) {
        var contexto = consulta.validarHistorico(empresaId, usuarioId, exercicioId, inicio, fim);
        LocalDate inicioExercicio = contexto.exercicio().getDataInicio();
        Map<UUID, ApuracaoSaldos> anteriores = new HashMap<>();
        if (inicio.isAfter(inicioExercicio)) {
            for (var total : partidas.somarMovimentosEscriturados(
                    empresaId, exercicioId, inicioExercicio, inicio.minusDays(1), inicio)) {
                anteriores.computeIfAbsent(total.getContaId(), id -> new ApuracaoSaldos(inicio))
                        .registrarTotais(total.getTipo(), total.getTotalAnterior(), BigDecimal.ZERO);
            }
        }
        var movimentosPorConta = partidas.buscarMovimentosEscriturados(empresaId, exercicioId, inicio, fim)
                .stream().collect(Collectors.groupingBy(MovimentoEscriturado::getContaId));

        List<LivroRazao> livros = new ArrayList<>();
        for (var conta : contas.buscarEstruturaDoPlano(empresaId)) {
            if (conta.getTipo() != TipoConta.ANALITICA) {
                continue;
            }
            var movimentos = movimentosPorConta.getOrDefault(conta.getId(), List.of());
            var saldos = anteriores.get(conta.getId());
            if (movimentos.isEmpty() && (saldos == null || saldos.saldoAtual().valor().signum() == 0)) {
                continue;
            }
            livros.add(montar(empresaId, exercicioId, inicio, fim, conta.getId(), conta, movimentos,
                    saldos == null ? new ApuracaoSaldos(inicio) : saldos));
        }
        return new LivroRazaoIntegral(empresaId, exercicioId, inicio, fim, livros);
    }

    private LivroRazao montar(UUID empresaId, UUID exercicioId, LocalDate inicio, LocalDate fim, UUID contaId,
                              DadosConta conta, List<MovimentoEscriturado> escriturados, ApuracaoSaldos apuracao) {
        List<LivroRazao.Movimento> movimentos = new ArrayList<>();
        for (MovimentoEscriturado partida : escriturados) {
            LocalDate data = partida.getData();
            apuracao.registrar(data, partida.getTipo(), partida.getValor());
            if (!data.isBefore(inicio)) {
                movimentos.add(new LivroRazao.Movimento(data, partida.getLancamentoId(), partida.getNumero(),
                        partida.getHistoricoLancamento(), partida.getOrigem(), partida.getStatus(),
                        partida.getPartidaId(), partida.getHistoricoPartida(), partida.getTipo(), partida.getValor(),
                        apuracao.saldoAtual()));
            }
        }
        return new LivroRazao(empresaId, exercicioId, inicio, fim,
                new LivroRazao.Conta(contaId, conta.getCodigo(), conta.getNome(), conta.getNatureza()),
                movimentos, apuracao.resumo());
    }
}
