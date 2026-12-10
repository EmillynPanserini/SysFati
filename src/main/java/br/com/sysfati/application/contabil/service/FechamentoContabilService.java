package br.com.sysfati.application.contabil.service;

import br.com.sysfati.application.contabil.dto.AberturaContabil.SaldoPorConta;
import br.com.sysfati.application.contabil.dto.Balancete.Conta;
import br.com.sysfati.application.contabil.dto.Balancete;
import br.com.sysfati.domain.contabil.entity.Empresa;
import br.com.sysfati.domain.contabil.entity.ExercicioContabil;
import br.com.sysfati.domain.contabil.entity.PeriodoContabil;
import br.com.sysfati.domain.contabil.entity.Usuario;
import br.com.sysfati.domain.contabil.enums.ClassificacaoBP;
import br.com.sysfati.domain.contabil.enums.GrupoConta;
import br.com.sysfati.domain.contabil.enums.OrigemLancamento;
import br.com.sysfati.domain.contabil.enums.StatusExercicio;
import br.com.sysfati.domain.contabil.enums.StatusLancamento;
import br.com.sysfati.domain.contabil.enums.StatusPeriodo;
import br.com.sysfati.domain.contabil.enums.TipoConta;
import br.com.sysfati.domain.contabil.enums.TipoPartida;
import br.com.sysfati.domain.contabil.ErroContabil.Conflito;
import br.com.sysfati.domain.contabil.ErroContabil.RecursoIndisponivel;
import br.com.sysfati.domain.contabil.repository.ContaContabilRepository;
import br.com.sysfati.domain.contabil.repository.ExercicioContabilRepository;
import br.com.sysfati.domain.contabil.repository.LancamentoContabilRepository;
import br.com.sysfati.domain.contabil.repository.PeriodoContabilRepository;
import br.com.sysfati.domain.contabil.repository.PlanoContasRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Encerramento de competências e do exercício, com transporte de saldos.
 *
 * <p><b>Competência:</b> só é encerrada com o Balancete equilibrado e conciliada com os módulos operacionais.
 * <b>Exercício:</b> o Balancete do ano deve estar equilibrado e conciliado; então, numa única transação:
 * (1) lançamento {@code ENCERRAMENTO} em 31/12 zera cada conta de resultado e leva o resultado líquido a Lucros
 * ou Prejuízos Acumulados (conforme o sinal); (2) o exercício seguinte é criado/continuado e recebe um lançamento
 * {@code ABERTURA} com os saldos patrimoniais, já incluindo o resultado; (3) dezembro e o exercício de origem são
 * encerrados e a operação é auditada. Se qualquer passo falhar, nada é gravado.
 *
 * <p>O histórico é preservado: os saldos do ano encerrado continuam consultáveis, e a DRE trata o lançamento de
 * encerramento como neutro para não zerar o resultado já apurado. Fechamento de exercício <b>movimentado</b>
 * exige confirmação explícita do usuário; a continuidade automática vale só para exercício vazio
 * ({@link CalendarioContabilService#prepararContinuidadeVazia}).
 */
@Service
@RequiredArgsConstructor
public class FechamentoContabilService {

    private static final String LUCROS_ACUMULADOS_MODELO_V1 = "3.3.001";
    private static final String PREJUIZOS_ACUMULADOS_MODELO_V1 = "3.3.002";

    private final ConsultaContabil consulta;
    private final ExercicioContabilRepository exercicios;
    private final PeriodoContabilRepository periodos;
    private final LancamentoContabilRepository lancamentos;
    private final PlanoContasRepository planos;
    private final ContaContabilRepository contas;
    private final BalanceteService balancete;
    private final ConciliacaoOperacionalService conciliacao;
    private final LancamentoContabilService escrituracao;
    private final EntityManager em;
    private final JdbcTemplate jdbc;
    private final CalendarioContabilService calendario;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PeriodoEncerrado encerrarPeriodo(UUID empresaId, UUID usuarioId, UUID exercicioId, UUID periodoId) {
        validarIsolamento();
        PeriodoContabil periodo = periodos.findByIdAndEmpresaIdAndExercicioId(periodoId, empresaId, exercicioId)
                .orElseThrow(() -> new RecursoIndisponivel("Período não pertence ao exercício da empresa."));
        ConsultaContabil.Contexto contexto = consulta.validar(
                empresaId, usuarioId, exercicioId, periodo.getDataInicio(), periodo.getDataFim());
        em.refresh(periodo, LockModeType.PESSIMISTIC_WRITE);
        em.refresh(contexto.exercicio(), LockModeType.PESSIMISTIC_WRITE);
        bloquearAutorizacao(contexto.empresa(), usuarioId);
        validarAberto(contexto.exercicio());
        if (periodo.getStatus() != StatusPeriodo.ABERTO) {
            throw new Conflito("O período deve estar aberto.");
        }
        if (periodo.getMes() == 12) {
            throw new Conflito("Dezembro é reservado para o encerramento anual.");
        }
        escrituracao.validarContinuidade(empresaId, contexto.exercicio());
        validarCalendarioAte(empresaId, exercicioId, periodo.getMes(),
                "Encerre primeiro os períodos anteriores cadastrados.");
        if (lancamentos.existsByEmpresaIdAndExercicioIdAndPeriodoIdAndStatus(
                empresaId, exercicioId, periodoId, StatusLancamento.RASCUNHO)) {
            throw new Conflito("O período possui lançamentos em rascunho.");
        }
        Balancete apurado = balancete.emitir(empresaId, usuarioId, exercicioId, periodo.getDataInicio(), periodo.getDataFim());
        validarEquilibrio(apurado);
        conciliacao.validarFechamento(apurado);
        periodo.encerrar();
        em.flush();
        auditar(empresaId, usuarioId, "PERIODO_CONTABIL", periodoId, "ENCERRAR_PERIODO",
                exercicioId, periodo.getDataFim(), null, null);
        return new PeriodoEncerrado(exercicioId, periodoId, periodo.getDataFim());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ExercicioEncerrado encerrarExercicio(UUID empresaId, UUID usuarioId, UUID exercicioId) {
        validarIsolamento();
        ExercicioContabil origem = exercicios.findByIdAndEmpresaId(exercicioId, empresaId)
                .orElseThrow(() -> new RecursoIndisponivel("Exercício não encontrado na empresa."));
        ConsultaContabil.Contexto contexto = consulta.validar(
                empresaId, usuarioId, exercicioId, origem.getDataInicio(), origem.getDataFim());
        if (origem.getAno() == 9999) {
            throw new Conflito("O próximo exercício está fora do calendário suportado.");
        }

        // Use a mesma serialização do cadastro antes de descobrir ou bloquear o sucessor.
        calendario.bloquearOrdemAnual(empresaId);
        List<PeriodoContabil> calendarioOrigem = calendario.bloquearPeriodos(empresaId, exercicioId);
        PeriodoContabil dezembro = calendarioOrigem.stream().filter(p -> p.getMes() == 12).findFirst()
                .orElseThrow(() -> new Conflito("Cadastre dezembro antes do encerramento anual."));
        short anoDestino = (short) (origem.getAno() + 1);
        ExercicioContabil destino = exercicios.findByEmpresaIdAndAno(empresaId, anoDestino).orElse(null);
        if (destino != null) {
            calendario.bloquearPeriodos(empresaId, destino.getId());
        }

        em.refresh(origem, LockModeType.PESSIMISTIC_WRITE);
        if (destino != null) {
            em.refresh(destino, LockModeType.PESSIMISTIC_WRITE);
        }
        validarAberto(origem);
        escrituracao.validarContinuidade(empresaId, origem);
        if (dezembro.getStatus() != StatusPeriodo.ABERTO) {
            throw new Conflito("Encerre os períodos anteriores cadastrados e mantenha dezembro aberto.");
        }
        validarCalendarioAte(empresaId, exercicioId, dezembro.getMes(),
                "Encerre os períodos anteriores cadastrados e mantenha dezembro aberto.");
        if (lancamentos.existsByEmpresaIdAndExercicioIdAndStatus(empresaId, exercicioId, StatusLancamento.RASCUNHO)) {
            throw new Conflito("O exercício possui lançamentos em rascunho.");
        }
        if (lancamentos.existsByEmpresaIdAndExercicioIdAndOrigemAndStatusIn(empresaId, exercicioId,
                OrigemLancamento.ENCERRAMENTO, Set.of(StatusLancamento.values()))) {
            throw new Conflito("O exercício já possui lançamento de encerramento.");
        }
        List<PeriodoContabil> calendarioDestino = destino == null ? List.of()
                : periodos.findAllByEmpresaIdAndExercicioIdOrderByMes(empresaId, destino.getId());
        validarDestino(empresaId, destino, calendarioDestino);
        Usuario usuario = bloquearAutorizacao(contexto.empresa(), usuarioId);
        Balancete apurado = balancete.emitir(empresaId, usuarioId, exercicioId, origem.getDataInicio(), origem.getDataFim());
        validarEquilibrio(apurado);
        conciliacao.validarFechamento(apurado);
        PartidasTecnicas tecnicas = prepararPartidas(empresaId, apurado);
        bloquearContas(empresaId, tecnicas);

        ExercicioContabil proximo = destino;
        if (proximo == null) {
            LocalDate inicio = origem.getDataFim().plusDays(1);
            proximo = exercicios.save(new ExercicioContabil(contexto.empresa(), anoDestino, inicio, inicio.plusYears(1).minusDays(1)));
        }
        PeriodoContabil janeiro = calendario.completar(proximo, 1, calendarioDestino).getFirst();
        UUID encerramentoId = escriturar(contexto.empresa(), usuario, origem, dezembro, origem.getDataFim(),
                "Encerramento anual de " + origem.getAno(), OrigemLancamento.ENCERRAMENTO, tecnicas.encerramento());
        proximo.receberContinuidadeDe(origem);
        UUID aberturaId = escriturar(contexto.empresa(), usuario, proximo, janeiro, proximo.getDataInicio(),
                "Continuidade patrimonial de " + origem.getAno(), OrigemLancamento.ABERTURA, tecnicas.abertura());

        dezembro.encerrar();
        origem.encerrar();
        em.flush();
        auditar(empresaId, usuarioId, "EXERCICIO_CONTABIL", origem.getId(), "ENCERRAR_EXERCICIO",
                origem.getId(), origem.getDataFim(), proximo.getId(), encerramentoId);
        auditar(empresaId, usuarioId, "EXERCICIO_CONTABIL", proximo.getId(), "TRANSPORTAR_SALDOS",
                origem.getId(), proximo.getDataInicio(), proximo.getId(), aberturaId);
        return new ExercicioEncerrado(origem.getId(), proximo.getId(), encerramentoId, aberturaId, tecnicas.resultado());
    }

    List<String> preverImpedimentos(UUID empresaId, UUID usuarioId, ExercicioContabil origem, Balancete apurado) {
        var pendencias = new java.util.LinkedHashSet<String>();
        var competencias = periodos.findAllByEmpresaIdAndExercicioIdOrderByMes(empresaId, origem.getId());
        int inicio = jdbc.queryForObject("select primeiro_mes_escrituracao(?)", Integer.class, origem.getId());
        for (int mes = inicio; mes <= 12; mes++) {
            final int esperado = mes;
            if (competencias.stream().noneMatch(p -> p.getMes() == esperado))
                pendencias.add("Complete o calendário: competência " + mes + " ausente.");
        }
        if (origem.getAno() == 9999) pendencias.add("O próximo exercício está fora do calendário suportado.");
        if (competencias.stream().anyMatch(p -> p.getMes() == 12 && p.getStatus() != StatusPeriodo.ABERTO))
            pendencias.add("Dezembro deve permanecer aberto para o fechamento anual.");
        var destino = exercicios.findByEmpresaIdAndAno(empresaId, (short) (origem.getAno() + 1)).orElse(null);
        try {
            validarDestino(empresaId, destino, destino == null ? List.of()
                    : periodos.findAllByEmpresaIdAndExercicioIdOrderByMes(empresaId, destino.getId()));
        } catch (Conflito ex) { pendencias.add(ex.getMessage()); }
        try { validarEquilibrio(apurado); conciliacao.validarFechamento(apurado); prepararPartidas(empresaId, apurado); }
        catch (Conflito ex) { pendencias.add(ex.getMessage()); }
        for (var periodo : competencias) {
            if (periodo.getStatus() != StatusPeriodo.ABERTO || periodo.getMes() == 12) continue;
            var mensal = balancete.emitir(empresaId, usuarioId, origem.getId(), periodo.getDataInicio(), periodo.getDataFim());
            try { validarEquilibrio(mensal); conciliacao.validarFechamento(mensal); }
            catch (Conflito ex) { pendencias.add("Competência " + periodo.getMes() + ": " + ex.getMessage()); }
        }
        return List.copyOf(pendencias);
    }

    private void validarCalendarioAte(UUID empresaId, UUID exercicioId, short mesAlvo, String erroAberto) {
        int inicio = jdbc.queryForObject("select primeiro_mes_escrituracao(?)", Integer.class, exercicioId);
        var calendario = periodos.findAllByEmpresaIdAndExercicioIdOrderByMes(empresaId, exercicioId).stream()
                .collect(Collectors.toMap(PeriodoContabil::getMes, PeriodoContabil::getStatus));
        for (short mes = (short) inicio; mes < mesAlvo; mes++) {
            StatusPeriodo estado = calendario.get(mes);
            if (estado == null) {
                throw new Conflito("O calendário possui lacuna na competência de mês " + mes + ".");
            }
            if (estado != StatusPeriodo.ENCERRADO) {
                throw new Conflito(erroAberto);
            }
        }
    }

    private void validarIsolamento() {
        if (!"read committed".equals(jdbc.queryForObject("show transaction_isolation", String.class))) {
            throw new IllegalStateException("O fechamento exige uma transação READ COMMITTED.");
        }
    }

    private Usuario bloquearAutorizacao(Empresa empresa, UUID usuarioId) {
        em.refresh(empresa, LockModeType.PESSIMISTIC_READ);
        Usuario usuario = em.find(Usuario.class, usuarioId);
        em.refresh(usuario, LockModeType.PESSIMISTIC_READ);
        if (!usuario.getId().equals(empresa.getUsuario().getId()) || !usuario.isAtivo()
                || !empresa.isAtiva() || empresa.getArquivadaEm() != null) {
            throw new RecursoIndisponivel("A autorização para o fechamento foi alterada.");
        }
        return usuario;
    }

    private void validarAberto(ExercicioContabil exercicio) {
        if (exercicio.getStatus() != StatusExercicio.ABERTO) {
            throw new Conflito("O exercício deve estar aberto.");
        }
    }

    private void validarDestino(UUID empresaId, ExercicioContabil destino, List<PeriodoContabil> calendario) {
        if (destino == null) {
            return;
        }
        if (destino.getStatus() != StatusExercicio.ABERTO || destino.getExercicioOrigemId() != null
                || calendario.stream().anyMatch(p -> p.getStatus() != StatusPeriodo.ABERTO)
                || lancamentos.existsByEmpresaIdAndExercicioIdAndStatusIn(empresaId, destino.getId(),
                        Set.of(StatusLancamento.CONFIRMADO, StatusLancamento.ESTORNADO))) {
            throw new Conflito("O exercício de destino está incompatível ou já possui escrituração.");
        }
    }

    private void validarEquilibrio(Balancete apurado) {
        Balancete.Equilibrio equilibrio = apurado.equilibrio();
        if (!equilibrio.saldoAnterior() || !equilibrio.movimentos() || !equilibrio.saldoFinal()) {
            throw new Conflito("A escrituração está desequilibrada no recorte do fechamento.");
        }
    }

    private PartidasTecnicas prepararPartidas(UUID empresaId, Balancete apurado) {
        Map<UUID, Conta> plano = apurado.linhas().stream().map(Balancete.Linha::conta)
                .collect(Collectors.toMap(Conta::id, conta -> conta));
        Map<UUID, BigDecimal> patrimoniais = new LinkedHashMap<>();
        List<SaldoPorConta> encerramento = new ArrayList<>();
        BigDecimal resultado = BigDecimal.ZERO;
        for (Balancete.Linha linha : apurado.linhas()) {
            Conta conta = linha.conta();
            BigDecimal saldo = linha.saldos().saldoFinal().valor();
            if (conta.tipo() != TipoConta.ANALITICA || saldo.signum() == 0) {
                continue;
            }
            if (ClassificacaoDemonstracoes.contaDeResultado(conta)) {
                ClassificacaoDemonstracoes.classificarDRE(conta, plano);
                adicionarPartidas(encerramento, conta, saldo.negate());
                resultado = resultado.subtract(saldo);
            } else {
                ClassificacaoDemonstracoes.classificarBP(conta, plano);
                patrimoniais.put(conta.id(), saldo);
            }
        }
        if (resultado.signum() != 0) {
            String codigo = resultado.signum() > 0 ? LUCROS_ACUMULADOS_MODELO_V1 : PREJUIZOS_ACUMULADOS_MODELO_V1;
            UUID contaId = contas.buscarContaDoModeloPadrao(empresaId, codigo)
                    .orElseThrow(() -> new Conflito("Conta patrimonial de resultado ausente no plano: " + codigo));
            Conta conta = plano.get(contaId);
            if (conta == null || conta.tipo() != TipoConta.ANALITICA || conta.grupo() != GrupoConta.PATRIMONIO_LIQUIDO
                    || conta.contaRedutora() || ClassificacaoDemonstracoes.classificarBP(conta, plano) != ClassificacaoBP.PATRIMONIO_LIQUIDO) {
                throw new Conflito("Conta patrimonial de resultado incompatível: " + codigo);
            }
            adicionarPartidas(encerramento, conta, resultado.negate());
            patrimoniais.merge(contaId, resultado.negate(), BigDecimal::add);
        }
        List<SaldoPorConta> abertura = new ArrayList<>();
        patrimoniais.forEach((contaId, saldo) -> adicionarPartidas(abertura, plano.get(contaId), saldo));
        return new PartidasTecnicas(encerramento, abertura, resultado);
    }

    private void adicionarPartidas(List<SaldoPorConta> partidas, Conta conta, BigDecimal saldo) {
        if (saldo.signum() == 0) {
            return;
        }
        if (!conta.ativa()) {
            throw new Conflito("Conta inativa com saldo a escriturar no fechamento: " + conta.codigo());
        }
        TipoPartida tipo = saldo.signum() > 0 ? TipoPartida.DEBITO : TipoPartida.CREDITO;
        LancamentoContabilService.adicionarSaldoEmPartidas(partidas, conta.id(), tipo, saldo.abs());
    }

    private void bloquearContas(UUID empresaId, PartidasTecnicas tecnicas) {
        Set<UUID> ids = java.util.stream.Stream.concat(tecnicas.encerramento().stream(), tecnicas.abertura().stream())
                .map(SaldoPorConta::contaId).collect(Collectors.toSet());
        if (!ids.isEmpty()) {
            UUID plano = planos.findByEmpresaId(empresaId).orElseThrow().getId();
            if (contas.bloquearContasAptas(plano, ids).size() != ids.size()) {
                throw new Conflito("As contas do fechamento devem permanecer analíticas e ativas.");
            }
        }
    }

    private UUID escriturar(Empresa empresa, Usuario usuario, ExercicioContabil exercicio, PeriodoContabil periodo,
                            LocalDate data, String historico, OrigemLancamento origem, List<SaldoPorConta> partidas) {
        if (partidas.isEmpty()) {
            return null;
        }
        return escrituracao.escriturarTecnico(empresa, usuario, exercicio, periodo, data, historico, origem, partidas).getId();
    }

    private void auditar(UUID empresa, UUID usuario, String entidade, UUID entidadeId, String acao,
                         UUID origem, LocalDate data, UUID destino, UUID lancamento) {
        jdbc.update("""
                insert into auditoria_evento (empresa_id, usuario_id, entidade, entidade_id, acao, dados_novos)
                values (?, ?, ?, ?, ?, jsonb_build_object('exercicioOrigemId', cast(? as uuid),
                        'dataContabil', cast(? as date), 'exercicioDestinoId', cast(? as uuid),
                        'lancamentoId', cast(? as uuid)))
                """, empresa, usuario, entidade, entidadeId, acao, origem, data, destino, lancamento);
    }

    public record PeriodoEncerrado(UUID exercicioId, UUID periodoId, LocalDate dataFinal) {
    }

    public record ExercicioEncerrado(UUID exercicioOrigemId, UUID exercicioDestinoId,
                                      UUID lancamentoEncerramentoId, UUID lancamentoAberturaId, BigDecimal resultado) {
    }

    private record PartidasTecnicas(List<SaldoPorConta> encerramento, List<SaldoPorConta> abertura, BigDecimal resultado) {
    }
}
