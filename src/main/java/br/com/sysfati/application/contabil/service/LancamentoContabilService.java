package br.com.sysfati.application.contabil.service;

import br.com.sysfati.application.contabil.dto.AberturaConfirmada;
import br.com.sysfati.application.contabil.dto.AberturaContabil;
import br.com.sysfati.application.contabil.dto.ReversaoOperacional;
import br.com.sysfati.domain.contabil.ApuracaoSaldos;
import br.com.sysfati.domain.contabil.entity.ContaContabil;
import br.com.sysfati.domain.contabil.entity.Empresa;
import br.com.sysfati.domain.contabil.entity.ExercicioContabil;
import br.com.sysfati.domain.contabil.entity.LancamentoContabil;
import br.com.sysfati.domain.contabil.entity.PartidaContabil;
import br.com.sysfati.domain.contabil.entity.PeriodoContabil;
import br.com.sysfati.domain.contabil.entity.PlanoContas;
import br.com.sysfati.domain.contabil.entity.Usuario;
import br.com.sysfati.domain.contabil.enums.OrigemLancamento;
import br.com.sysfati.domain.contabil.enums.StatusExercicio;
import br.com.sysfati.domain.contabil.enums.StatusLancamento;
import br.com.sysfati.domain.contabil.enums.StatusPeriodo;
import br.com.sysfati.domain.contabil.enums.TipoPartida;
import br.com.sysfati.domain.contabil.ErroContabil.Conflito;
import br.com.sysfati.domain.contabil.ErroContabil.Invariante;
import br.com.sysfati.domain.contabil.ErroContabil.RecursoIndisponivel;
import br.com.sysfati.domain.contabil.ErroContabil.RegraViolada;
import br.com.sysfati.domain.contabil.repository.ContaContabilRepository;
import br.com.sysfati.domain.contabil.repository.EmpresaRepository;
import br.com.sysfati.domain.contabil.repository.ExercicioContabilRepository;
import br.com.sysfati.domain.contabil.repository.LancamentoContabilRepository;
import br.com.sysfati.domain.contabil.repository.MovimentoEstoqueRepository;
import br.com.sysfati.domain.contabil.repository.PartidaContabilRepository.DadosPartida;
import br.com.sysfati.domain.contabil.repository.PartidaContabilRepository;
import br.com.sysfati.domain.contabil.repository.PeriodoContabilRepository;
import br.com.sysfati.domain.contabil.repository.PlanoContasRepository;
import br.com.sysfati.domain.contabil.repository.SequenciaLancamentoRepository;
import br.com.sysfati.domain.contabil.repository.UsuarioRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** O usuarioId deve identificar o usuário autenticado pelo chamador. */
/**
 * Núcleo da escrituração: único ponto que cria, confirma e estorna lançamentos.
 *
 * <p><b>Escrituração única.</b> Diário, Razão, Balancete, BP, DRE e DFC são consultas sobre as mesmas partidas
 * de lançamentos {@code CONFIRMADO}/{@code ESTORNADO}; nenhum módulo mantém saldo próprio. Estoque e
 * Balancete Inicial também escrituram por aqui (origens {@link OrigemLancamento}), sem duplicar fatos.
 *
 * <p><b>Partidas dobradas.</b> A confirmação exige débitos = créditos e contas analíticas, ativas e do plano do
 * lançamento (ver {@code validarPartidasParaConfirmacao}). Débito e crédito são <i>tipos</i> de partida, sempre com valor
 * positivo; o sinal de um saldo depende da natureza da conta, nunca do tipo.
 *
 * <p><b>Precisão.</b> Valores são {@code BigDecimal} com escala 2 (NUMERIC(19,2) no banco, até 17 dígitos
 * inteiros — {@link #LIMITE_PARTIDA}); {@link PartidaContabil#normalizarValor} rejeita centavos excedentes em vez
 * de arredondar. Saldos técnicos acima do limite de uma
 * partida são fracionados por {@code adicionarSaldoEmPartidas}.
 *
 * <p><b>Imutabilidade.</b> Rascunhos não têm número e podem ser excluídos. Após confirmar, o lançamento não é
 * editado nem apagado: a correção é um estorno vinculado ({@code estornoDe}) com partidas invertidas; o original
 * passa a {@code ESTORNADO} na mesma transação da confirmação do estorno. O rascunho de estorno reserva o original
 * (unicidade) e a reserva é liberada ao excluí-lo.
 *
 * <p><b>Numeração e concorrência.</b> O número é alocado só na confirmação, por empresa/exercício, com um
 * UPSERT atômico em {@code sequencia_lancamento}. Todas as confirmações serializam nessa linha, o que também
 * decide a ordem de escrituração entre transações concorrentes. A ordem de bloqueio é fixa — lançamentos,
 * período, exercício, empresa, usuário, contas por ID, sequência — para evitar deadlocks; alterá-la exige
 * revisar os testes de concorrência.
 *
 * <p><b>Transações.</b> Cada operação pública é atômica: falhas após numerar ou parcialmente gravar desfazem tudo,
 * mantendo a numeração sem lacunas. Os métodos {@code MANDATORY} só podem ser chamados por serviços que já
 * abriram a transação (estoque, ativos), garantindo que o fato operacional e o lançamento nasçam juntos.
 */
@Service
public class LancamentoContabilService {

    private static final BigDecimal LIMITE_PARTIDA = new BigDecimal("99999999999999999.99");
    private static final Set<StatusLancamento> STATUS_ESCRITURADOS =
            Set.of(StatusLancamento.CONFIRMADO, StatusLancamento.ESTORNADO);

    private final UsuarioRepository usuarioRepository;
    private final EmpresaRepository empresaRepository;
    private final ExercicioContabilRepository exercicioRepository;
    private final PeriodoContabilRepository periodoRepository;
    private final PlanoContasRepository planoContasRepository;
    private final LancamentoContabilRepository lancamentoRepository;
    private final ContaContabilRepository contaRepository;
    private final PartidaContabilRepository partidaRepository;
    private final SequenciaLancamentoRepository sequenciaRepository;
    private final MovimentoEstoqueRepository movimentosEstoque;
    private final EntityManager entityManager;
    private final JdbcTemplate jdbc;
    private final AuditoriaCadastroContabil auditoria;

    public LancamentoContabilService(
            UsuarioRepository usuarioRepository,
            EmpresaRepository empresaRepository,
            ExercicioContabilRepository exercicioRepository,
            PeriodoContabilRepository periodoRepository,
            PlanoContasRepository planoContasRepository,
            LancamentoContabilRepository lancamentoRepository,
            ContaContabilRepository contaRepository,
            PartidaContabilRepository partidaRepository,
            SequenciaLancamentoRepository sequenciaRepository,
            MovimentoEstoqueRepository movimentosEstoque,
            EntityManager entityManager, JdbcTemplate jdbc, AuditoriaCadastroContabil auditoria
    ) {
        this.usuarioRepository = usuarioRepository;
        this.empresaRepository = empresaRepository;
        this.exercicioRepository = exercicioRepository;
        this.periodoRepository = periodoRepository;
        this.planoContasRepository = planoContasRepository;
        this.lancamentoRepository = lancamentoRepository;
        this.contaRepository = contaRepository;
        this.partidaRepository = partidaRepository;
        this.sequenciaRepository = sequenciaRepository;
        this.movimentosEstoque = movimentosEstoque;
        this.entityManager = entityManager;
        this.jdbc = jdbc;
        this.auditoria = auditoria;
    }

    @Transactional
    public LancamentoContabil criarRascunho(
            UUID empresaId, UUID usuarioId, UUID exercicioId, UUID periodoId,
            LocalDate data, String historico
    ) {
        Usuario usuario = buscarUsuarioAtivo(usuarioId);
        Empresa empresa = buscarEmpresaAutorizada(empresaId, usuarioId);

        ExercicioContabil exercicio = buscarExercicio(empresaId, exercicioId);
        PeriodoContabil periodo = buscarPeriodo(empresaId, exercicioId, periodoId);

        bloquearEValidarDestino(exercicio, periodo, empresa, usuario, data);

        PlanoContas plano = planoContasRepository.findByEmpresaId(empresaId)
                .orElseThrow(() -> new IllegalStateException("A empresa não possui plano de contas."));
        LancamentoContabil lancamento = lancamentoRepository.save(new LancamentoContabil(
                empresa, exercicio, periodo, plano, usuario, data, historico, OrigemLancamento.MANUAL
        ));
        registrarAuditoria(lancamento, usuarioId, "CRIAR_RASCUNHO_MANUAL", null, dadosAuditoria(lancamento));
        return lancamento;
    }

    @Transactional
    public AberturaConfirmada registrarSaldosIniciais(AberturaContabil abertura) {
        if (abertura == null) {
            throw new RegraViolada("A solicitação de abertura deve ser informada.");
        }
        Usuario usuario = buscarUsuarioAtivo(abertura.usuarioId());
        Empresa empresa = buscarEmpresaAutorizada(abertura.empresaId(), abertura.usuarioId());
        ExercicioContabil exercicio = buscarExercicio(empresa.getId(), abertura.exercicioId());
        PeriodoContabil periodo = buscarPeriodo(empresa.getId(), exercicio.getId(), abertura.periodoId());
        bloquearEValidarDestino(exercicio, periodo, empresa, usuario, abertura.data());
        if (abertura.saldos().size() < 2) {
            throw new RegraViolada("Informe pelo menos duas contas com saldo.");
        }

        PlanoContas plano = planoContasRepository.findByEmpresaId(empresa.getId())
                .orElseThrow(() -> new IllegalStateException("A empresa não possui plano de contas."));
        LancamentoContabil lancamento = new LancamentoContabil(
                empresa, exercicio, periodo, plano, usuario, abertura.data(), abertura.historico(), OrigemLancamento.ABERTURA
        );
        lancamentoRepository.save(lancamento);
        Set<UUID> contasInformadas = new HashSet<>();
        List<PartidaContabil> partidas = new ArrayList<>();
        for (AberturaContabil.SaldoPorConta saldo : abertura.saldos()) {
            if (saldo.contaId() == null || !contasInformadas.add(saldo.contaId())) {
                throw new RegraViolada("Informe cada conta uma única vez na abertura.");
            }
            ContaContabil conta = buscarContaDoLancamento(lancamento, saldo.contaId());
            partidas.add(partidaRepository.save(new PartidaContabil(lancamento, conta, saldo.tipo(), saldo.valor(), null)));
        }
        partidaRepository.flush();
        validarConfirmacao(lancamento, empresa, usuario);
        registrarConfirmacao(lancamento, usuario);
        var novos = dadosAuditoria(lancamento);
        aberturaAnteriorEstornada(empresa.getId(), exercicio.getId()).ifPresent(id -> novos.put("substituiAberturaId", id));
        incluirPartidasNaAuditoria(novos, partidas);
        registrarAuditoria(lancamento, usuario.getId(), "REGISTRAR_SALDOS_INICIAIS", null, novos);
        return new AberturaConfirmada(lancamento.getId(), empresa.getId(), exercicio.getId(), periodo.getId(),
                lancamento.getNumero(), lancamento.getData(), lancamento.getOrigem(),
                lancamento.getConfirmadoPor().getId(), lancamento.getConfirmadoEm());
    }

    @Transactional(readOnly = true)
    public Map<String, Object> elegibilidadeAbertura(UUID empresaId, UUID usuarioId, UUID exercicioId) {
        buscarUsuarioAtivo(usuarioId);
        buscarEmpresaAutorizada(empresaId, usuarioId);
        var exercicio = buscarExercicio(empresaId, exercicioId);
        try {
            if (exercicio.getStatus() != br.com.sysfati.domain.contabil.enums.StatusExercicio.ABERTO)
                throw new Conflito("O exercício deve estar aberto.");
            validarPoliticaAbertura(empresaId, exercicio);
            return Map.of("permitida", true, "motivo", "Informe os saldos; a confirmação validará a data e as dependências.");
        } catch (Conflito ex) { return Map.of("permitida", false, "motivo", ex.getMessage()); }
    }

    @Transactional
    public PartidaContabil adicionarPartida(
            UUID empresaId, UUID usuarioId, UUID lancamentoId, UUID contaId,
            TipoPartida tipo, BigDecimal valor, String historico
    ) {
        LancamentoContabil lancamento = bloquearRascunhoAutorizado(empresaId, usuarioId, lancamentoId);
        ContaContabil conta = buscarContaDoLancamento(lancamento, contaId);

        PartidaContabil partida = partidaRepository.save(new PartidaContabil(lancamento, conta, tipo, valor, historico));
        auditoria.registrar(empresaId, usuarioId, "PARTIDA_CONTABIL", partida.getId(), "INCLUIR_PARTIDA",
                null, dadosAuditoria(lancamento, partida));
        return partida;
    }

    private ContaContabil buscarContaDoLancamento(LancamentoContabil lancamento, UUID contaId) {
        return contaRepository.findByIdAndPlanoContasId(contaId, lancamento.getPlanoContasId())
                .orElseThrow(() -> new RecursoIndisponivel("Conta não encontrada no plano do lançamento."));
    }

    static void adicionarSaldoEmPartidas(List<AberturaContabil.SaldoPorConta> partidas, UUID contaId,
                                         TipoPartida tipo, BigDecimal restante) {
        while (restante.signum() > 0) {
            BigDecimal valor = restante.min(LIMITE_PARTIDA);
            partidas.add(new AberturaContabil.SaldoPorConta(contaId, tipo, valor));
            restante = restante.subtract(valor);
        }
    }

    LancamentoContabil escriturarTecnico(Empresa empresa, Usuario usuario, ExercicioContabil exercicio,
                                         PeriodoContabil periodo, LocalDate data, String historico,
                                         OrigemLancamento origem, List<AberturaContabil.SaldoPorConta> saldos) {
        PlanoContas plano = planoContasRepository.findByEmpresaId(empresa.getId())
                .orElseThrow(() -> new IllegalStateException("A empresa não possui plano de contas."));
        LancamentoContabil lancamento = lancamentoRepository.save(
                new LancamentoContabil(empresa, exercicio, periodo, plano, usuario, data, historico, origem));
        for (AberturaContabil.SaldoPorConta saldo : saldos) {
            ContaContabil conta = buscarContaDoLancamento(lancamento, saldo.contaId());
            partidaRepository.save(new PartidaContabil(lancamento, conta, saldo.tipo(), saldo.valor(), null));
        }
        partidaRepository.flush();
        validarCalendario(exercicio, periodo, data);
        validarPartidasParaConfirmacao(lancamento, buscarPartidas(lancamento));
        registrarConfirmacao(lancamento, usuario);
        return lancamento;
    }

    @Transactional
    public void removerPartida(UUID empresaId, UUID usuarioId, UUID lancamentoId, UUID partidaId) {
        LancamentoContabil lancamento = bloquearRascunhoAutorizado(empresaId, usuarioId, lancamentoId);
        PartidaContabil partida = partidaRepository.findByIdAndLancamentoId(partidaId, lancamento.getId())
                .orElseThrow(() -> new RecursoIndisponivel("Partida não encontrada no lançamento."));
        var anterior = dadosAuditoria(lancamento, partida);
        partidaRepository.delete(partida);
        auditoria.registrar(empresaId, usuarioId, "PARTIDA_CONTABIL", partidaId, "REMOVER_PARTIDA", anterior, null);
    }

    @Transactional
    public LancamentoContabil confirmarLancamento(UUID empresaId, UUID usuarioId, UUID lancamentoId) {
        Usuario usuario = buscarUsuarioAtivo(usuarioId);
        Empresa empresa = buscarEmpresaAutorizada(empresaId, usuarioId);
        LancamentoContabil lancamento = bloquearLancamentoAtualizado(empresaId, lancamentoId);
        validarRascunho(lancamento, "O lançamento deve estar em rascunho.");
        if (lancamento.getOrigem() == OrigemLancamento.ESTORNO) {
            throw new Conflito("A confirmação de estorno exige o tratamento do lançamento original.");
        }
        if (lancamento.getOrigem() == OrigemLancamento.ENCERRAMENTO) {
            throw new Conflito("A confirmação técnica deve ocorrer no fechamento anual.");
        }

        validarConfirmacao(lancamento, empresa, usuario);
        var anterior = dadosAuditoria(lancamento);
        registrarConfirmacao(lancamento, usuario);
        registrarAuditoria(lancamento, usuarioId, "CONFIRMAR_LANCAMENTO_MANUAL", anterior, dadosAuditoria(lancamento));
        return lancamento;
    }

    @Transactional
    public LancamentoContabil criarRascunhoEstorno(
            UUID empresaId, UUID usuarioId, UUID lancamentoOriginalId, UUID exercicioDestinoId,
            UUID periodoDestinoId, LocalDate data, String historico
    ) {
        Usuario usuario = buscarUsuarioAtivo(usuarioId);
        Empresa empresa = buscarEmpresaAutorizada(empresaId, usuarioId);
        LancamentoContabil original = bloquearLancamentoAtualizado(empresaId, lancamentoOriginalId);
        validarOriginalConfirmado(original);
        validarOrigemEstornavel(original);
        if (lancamentoRepository.findByEstornoDeIdAndEmpresaId(original.getId(), empresaId).isPresent()) {
            throw new Conflito("O lançamento original já possui um estorno associado.");
        }
        validarDataEstorno(original, data);

        ExercicioContabil exercicio = buscarExercicio(empresaId, exercicioDestinoId);
        PeriodoContabil periodo = buscarPeriodo(empresaId, exercicioDestinoId, periodoDestinoId);
        bloquearEValidarDestino(exercicio, periodo, empresa, usuario, data);
        LancamentoContabil estorno = gravarRascunhoInvertido(original, exercicio, periodo, usuario, data, historico);
        registrarAuditoria(estorno, usuarioId, "CRIAR_RASCUNHO_ESTORNO", null, dadosAuditoriaEstorno(original, estorno));
        return estorno;
    }

    private LancamentoContabil gravarRascunhoInvertido(LancamentoContabil original, ExercicioContabil exercicio,
                                                       PeriodoContabil periodo, Usuario usuario, LocalDate data,
                                                       String historico) {
        List<DadosPartida> partidas = buscarPartidas(original);
        validarPartidasParaConfirmacao(original, partidas);

        LancamentoContabil estorno = lancamentoRepository.save(
                LancamentoContabil.criarEstorno(original, exercicio, periodo, usuario, data, historico)
        );
        partidaRepository.saveAllAndFlush(partidas.stream()
                .map(partida -> new PartidaContabil(estorno, contaRepository.getReferenceById(partida.getContaContabilId()),
                        inverter(partida.getTipo()), partida.getValor(), partida.getHistorico()))
                .toList());
        return estorno;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    EstornoOperacional prepararEstornoOperacional(UUID empresaId, UUID usuarioId, UUID lancamentoId,
                                                  OrigemLancamento origem, UUID periodoId, LocalDate data) {
        Usuario usuario = buscarUsuarioAtivo(usuarioId);
        Empresa empresa = buscarEmpresaAutorizada(empresaId, usuarioId);
        LancamentoContabil original = bloquearLancamentoAtualizado(empresaId, lancamentoId);
        validarOriginalConfirmado(original);
        if (original.getOrigem() != origem
                || lancamentoRepository.findByEstornoDeIdAndEmpresaId(original.getId(), empresaId).isPresent()) {
            throw new Conflito("A operação não corresponde à origem esperada ou já possui estorno.");
        }
        validarDataEstorno(original, data);
        ExercicioContabil exercicio = buscarExercicio(empresaId, original.getExercicioId());
        PeriodoContabil periodoOriginal = buscarPeriodo(empresaId, exercicio.getId(), original.getPeriodoId());
        PeriodoContabil destino = buscarPeriodo(empresaId, exercicio.getId(), periodoId);
        if (data.isBefore(destino.getDataInicio()) || data.isAfter(destino.getDataFim())) {
            throw new RegraViolada("A data da reversão deve estar dentro do período de destino.");
        }
        // Os períodos são bloqueados em ordem cronológica antes do exercício e do controle auxiliar.
        entityManager.refresh(periodoOriginal, LockModeType.PESSIMISTIC_READ);
        bloquearEValidarDestino(exercicio, destino, empresa, usuario, data);
        validarCalendario(exercicio, periodoOriginal, original.getData());
        validarContinuidade(empresaId, exercicio);
        return new EstornoOperacional(original, exercicio, destino, usuario, data);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    LancamentoContabil escriturarEstornoOperacional(EstornoOperacional operacao, String historico) {
        LancamentoContabil original = operacao.original();
        LancamentoContabil estorno = gravarRascunhoInvertido(original, operacao.exercicio(), operacao.periodo(),
                operacao.usuario(), operacao.data(), historico);
        confirmarInversao(original, estorno, operacao.usuario(), buscarPartidas(estorno));
        return estorno;
    }

    @Transactional
    public LancamentoContabil confirmarEstorno(UUID empresaId, UUID usuarioId, UUID estornoId) {
        Usuario usuario = buscarUsuarioAtivo(usuarioId);
        Empresa empresa = buscarEmpresaAutorizada(empresaId, usuarioId);
        EstornoBloqueado vinculo = bloquearEstorno(empresaId, estornoId);
        LancamentoContabil original = vinculo.original();
        LancamentoContabil estorno = vinculo.estorno();
        validarOrigemEstornavel(original);
        validarDataEstorno(original, estorno.getData());
        if (!original.getPlanoContasId().equals(estorno.getPlanoContasId())) {
            throw new Conflito("O estorno deve utilizar o plano de contas do original.");
        }

        List<DadosPartida> partidas = validarConfirmacao(estorno, empresa, usuario);
        var anterior = dadosAuditoriaEstorno(original, estorno);
        confirmarInversao(original, estorno, usuario, partidas);
        registrarAuditoria(estorno, usuarioId, "CONFIRMAR_ESTORNO_MANUAL", anterior,
                dadosAuditoriaEstorno(original, estorno));
        return estorno;
    }

    private void confirmarInversao(LancamentoContabil original, LancamentoContabil estorno, Usuario usuario,
                                    List<DadosPartida> partidas) {
        if (!contarPartidas(buscarPartidas(original), true).equals(contarPartidas(partidas, false))) {
            throw new Invariante("As partidas do estorno não correspondem à inversão integral do original.");
        }
        registrarConfirmacao(estorno, usuario);
        original.marcarComoEstornado();
        lancamentoRepository.flush();
    }

    LancamentoContabil buscarEstornoEfetivo(LancamentoContabil original) {
        if (original.getStatus() != StatusLancamento.ESTORNADO) {
            return null;
        }
        return lancamentoRepository.findByEstornoDeIdAndEmpresaId(original.getId(), original.getEmpresaId())
                .filter(estorno -> estorno.getStatus() == StatusLancamento.CONFIRMADO)
                .orElseThrow(() -> new IllegalStateException("O lançamento estornado não possui inversão confirmada."));
    }

    ReversaoOperacional auditarEstornoOperacional(UUID empresaId, UUID usuarioId, String entidade, UUID operacaoId,
                                                 LocalDate data, LancamentoContabil estorno, String historico) {
        if (historico == null || historico.isBlank()) {
            throw new RegraViolada("Informe o histórico da reversão.");
        }
        var reversao = referenciaEstorno(operacaoId, estorno, data, usuarioId);
        jdbc.update("""
                insert into auditoria_evento (empresa_id, usuario_id, entidade, entidade_id, acao, dados_novos)
                values (?, ?, ?, ?, 'ESTORNAR', jsonb_build_object(
                    'lancamentoOriginalId', cast(? as uuid), 'lancamentoEstornoId', cast(? as uuid),
                    'numeroContabil', cast(? as bigint), 'data', cast(? as date), 'historico', cast(? as text)))
                """, empresaId, usuarioId, entidade, operacaoId, reversao.lancamentoOriginalId(),
                reversao.lancamentoEstornoId(), reversao.numeroContabil(), data, historico.trim());
        return reversao;
    }

    static ReversaoOperacional referenciaEstorno(UUID operacaoId, LancamentoContabil estorno,
                                                  LocalDate data, UUID usuarioId) {
        return new ReversaoOperacional(operacaoId, estorno == null ? null : estorno.getEstornoDeId(),
                estorno == null ? null : estorno.getId(), estorno == null ? null : estorno.getNumero(), data, usuarioId);
    }

    @Transactional
    public void cancelarRascunho(UUID empresaId, UUID usuarioId, UUID lancamentoId) {
        Usuario usuario = buscarUsuarioAtivo(usuarioId);
        Empresa empresa = buscarEmpresaAutorizada(empresaId, usuarioId);
        LancamentoContabil lancamento = bloquearLancamentoAtualizado(empresaId, lancamentoId);
        bloquearEValidarAutorizacao(empresa, usuario);

        validarRascunho(lancamento, "Somente rascunhos podem ser cancelados.");
        if (lancamento.getOrigem() != OrigemLancamento.MANUAL || lancamento.getNumero() != null
                || lancamento.getConfirmadoEm() != null || lancamento.getConfirmadoPor() != null) {
            throw new Conflito("Somente rascunhos manuais sem confirmação podem ser cancelados neste fluxo.");
        }

        List<PartidaContabil> partidas = partidaRepository.findAllByLancamentoIdOrderByIdAsc(lancamentoId);
        var anterior = dadosAuditoria(lancamento);
        incluirPartidasNaAuditoria(anterior, partidas);

        excluirRascunho(lancamento, partidas);
        registrarAuditoria(lancamento, usuarioId, "CANCELAR_RASCUNHO_MANUAL", anterior, null);
    }

    @Transactional
    public void cancelarRascunhoEstorno(UUID empresaId, UUID usuarioId, UUID estornoId) {
        Usuario usuario = buscarUsuarioAtivo(usuarioId);
        Empresa empresa = buscarEmpresaAutorizada(empresaId, usuarioId);
        EstornoBloqueado vinculo = bloquearEstorno(empresaId, estornoId);
        LancamentoContabil estorno = vinculo.estorno();
        bloquearEValidarAutorizacao(empresa, usuario);

        List<PartidaContabil> partidas = partidaRepository.findAllByLancamentoIdOrderByIdAsc(estornoId);
        var anterior = dadosAuditoriaEstorno(vinculo.original(), estorno);
        incluirPartidasNaAuditoria(anterior, partidas);
        excluirRascunho(estorno, partidas);
        registrarAuditoria(estorno, usuarioId, "CANCELAR_RASCUNHO_ESTORNO", anterior, null);
    }

    private void registrarAuditoria(LancamentoContabil lancamento, UUID usuarioId, String acao,
                                    Map<String, Object> anterior, Map<String, Object> novo) {
        auditoria.registrar(lancamento.getEmpresaId(), usuarioId, "LANCAMENTO_CONTABIL", lancamento.getId(),
                acao, anterior, novo);
    }

    private static Map<String, Object> dadosAuditoria(LancamentoContabil lancamento) {
        Map<String, Object> dados = new HashMap<>(Map.<String, Object>of("lancamentoId", lancamento.getId(),
                "exercicioId", lancamento.getExercicioId(), "periodoId", lancamento.getPeriodoId(),
                "dataContabil", lancamento.getData(), "origem", lancamento.getOrigem(),
                "status", lancamento.getStatus()));
        if (lancamento.getNumero() != null) {
            dados.put("numeroContabil", lancamento.getNumero());
        }
        return dados;
    }

    private static Map<String, Object> dadosAuditoriaEstorno(LancamentoContabil original, LancamentoContabil estorno) {
        var dados = dadosAuditoria(estorno);
        dados.put("lancamentoOriginalId", original.getId());
        dados.put("lancamentoEstornoId", estorno.getId());
        dados.put("statusOriginal", original.getStatus());
        return dados;
    }

    private static Map<String, Object> dadosAuditoria(LancamentoContabil lancamento, PartidaContabil partida) {
        var dados = dadosAuditoria(lancamento);
        dados.putAll(dadosPartida(partida));
        return dados;
    }

    private static Map<String, Object> dadosPartida(PartidaContabil partida) {
        return Map.of("id", partida.getId(), "contaId", partida.getContaContabilId(),
                "tipo", partida.getTipo(), "valor", partida.getValor());
    }

    private static void incluirPartidasNaAuditoria(Map<String, Object> dados, List<PartidaContabil> partidas) {
        dados.put("quantidadePartidas", partidas.size());
        dados.put("partidas", partidas.stream().map(LancamentoContabilService::dadosPartida).toList());
    }

    private void excluirRascunho(LancamentoContabil lancamento, List<PartidaContabil> partidas) {
        partidaRepository.deleteAll(partidas);
        partidaRepository.flush();
        lancamentoRepository.delete(lancamento);
        lancamentoRepository.flush();
    }

    private EstornoBloqueado bloquearEstorno(UUID empresaId, UUID estornoId) {
        LancamentoContabil referencia = lancamentoRepository.findByIdAndEmpresaId(estornoId, empresaId)
                .orElseThrow(() -> new RecursoIndisponivel("Lançamento não encontrado na empresa."));
        UUID originalId = referencia.getEstornoDeId();
        if (referencia.getOrigem() != OrigemLancamento.ESTORNO || originalId == null) {
            throw new RegraViolada("O lançamento informado não é um estorno.");
        }

        // Criação, confirmação e cancelamento serializam a reserva pelo original primeiro.
        LancamentoContabil original = bloquearLancamentoAtualizado(empresaId, originalId);
        LancamentoContabil estorno = bloquearLancamentoAtualizado(empresaId, estornoId);
        if (estorno.getOrigem() != OrigemLancamento.ESTORNO || !originalId.equals(estorno.getEstornoDeId())) {
            throw new Conflito("O vínculo do estorno foi alterado.");
        }
        validarRascunho(estorno, "O estorno deve estar em rascunho.");
        validarOriginalConfirmado(original);
        return new EstornoBloqueado(original, estorno);
    }

    private void validarOriginalConfirmado(LancamentoContabil original) {
        if (original.getStatus() != StatusLancamento.CONFIRMADO) {
            throw new Conflito("O lançamento original deve estar confirmado.");
        }
    }

    private void validarOrigemEstornavel(LancamentoContabil original) {
        switch (original.getOrigem()) {
            case MANUAL -> { }
            case ABERTURA -> {
                ExercicioContabil exercicio = buscarExercicio(original.getEmpresaId(), original.getExercicioId());
                if (exercicio.getExercicioOrigemId() != null) {
                    throw new Conflito("A abertura automatizada não pode ser estornada pelo fluxo genérico.");
                }
                if (movimentosEstoque.existeVinculado(original.getEmpresaId(), original.getId())) {
                    throw new Conflito("A abertura vinculada a lotes iniciais exige reversão pelo módulo de estoque.");
                }
            }
            case ESTORNO -> throw new Conflito("Um lançamento de estorno não pode ser estornado.");
            case ENCERRAMENTO -> throw new Conflito("Um lançamento de encerramento não pode ser estornado.");
            default -> throw new Conflito("O lançamento exige reversão pelo módulo de origem.");
        }
    }

    private void validarDataEstorno(LancamentoContabil original, LocalDate data) {
        if (data == null || data.isBefore(original.getData())) {
            throw new RegraViolada("A data do estorno deve ser igual ou posterior à data do original.");
        }
    }

    private Map<ChavePartida, Long> contarPartidas(List<DadosPartida> partidas, boolean inverterTipo) {
        return partidas.stream().collect(Collectors.groupingBy(
                partida -> new ChavePartida(partida.getContaContabilId(),
                        inverterTipo ? inverter(partida.getTipo()) : partida.getTipo(),
                        PartidaContabil.normalizarValor(partida.getValor())),
                Collectors.counting()
        ));
    }

    private TipoPartida inverter(TipoPartida tipo) {
        return switch (tipo) {
            case DEBITO -> TipoPartida.CREDITO;
            case CREDITO -> TipoPartida.DEBITO;
        };
    }

    private List<DadosPartida> buscarPartidas(LancamentoContabil lancamento) {
        return partidaRepository.findAllProjetadasByLancamentoIdOrderByIdAsc(lancamento.getId());
    }

    private List<DadosPartida> validarConfirmacao(LancamentoContabil lancamento, Empresa empresa, Usuario usuario) {
        ExercicioContabil exercicio = buscarExercicio(empresa.getId(), lancamento.getExercicioId());
        PeriodoContabil periodo = buscarPeriodo(empresa.getId(), exercicio.getId(), lancamento.getPeriodoId());
        bloquearEValidarDestino(exercicio, periodo, empresa, usuario, lancamento.getData());
        if (lancamento.getOrigem() == OrigemLancamento.ABERTURA) {
            validarPoliticaAbertura(empresa.getId(), exercicio);
        } else {
            validarContinuidade(empresa.getId(), exercicio);
        }
        List<DadosPartida> partidas = buscarPartidas(lancamento);
        validarPartidasParaConfirmacao(lancamento, partidas);
        return partidas;
    }

    void validarContinuidade(UUID empresaId, ExercicioContabil exercicio) {
        if (exercicio.getExercicioOrigemId() == null
                && exercicioRepository.existsByEmpresaIdAndAnoLessThan(empresaId, exercicio.getAno())) {
            throw new Conflito("Conclua o fechamento e a continuidade do exercício anterior antes de confirmar.");
        }
    }

    void validarAcessoOperacional(UUID empresaId, UUID usuarioId) {
        buscarUsuarioAtivo(usuarioId);
        buscarEmpresaAutorizada(empresaId, usuarioId);
    }

    void bloquearAcessoOperacional(UUID empresaId, UUID usuarioId) {
        Usuario usuario = buscarUsuarioAtivo(usuarioId);
        Empresa empresa = buscarEmpresaAutorizada(empresaId, usuarioId);
        bloquearEValidarAutorizacao(empresa, usuario);
    }

    LancamentoContabil bloquearAberturaParaImportacao(UUID empresaId, UUID usuarioId, UUID aberturaId,
                                                      LockModeType bloqueioExercicio) {
        Usuario usuario = buscarUsuarioAtivo(usuarioId);
        Empresa empresa = buscarEmpresaAutorizada(empresaId, usuarioId);
        LancamentoContabil abertura = bloquearLancamentoAtualizado(empresaId, aberturaId);
        if (abertura.getOrigem() != OrigemLancamento.ABERTURA || abertura.getStatus() != StatusLancamento.CONFIRMADO) {
            throw new Conflito("Informe uma abertura de migração confirmada.");
        }
        ExercicioContabil exercicio = buscarExercicio(empresaId, abertura.getExercicioId());
        PeriodoContabil periodo = buscarPeriodo(empresaId, exercicio.getId(), abertura.getPeriodoId());
        bloquearEValidarDestino(exercicio, periodo, empresa, usuario, abertura.getData(), bloqueioExercicio);
        if (exercicio.getExercicioOrigemId() != null
                || exercicioRepository.existsByEmpresaIdAndAnoLessThan(empresaId, exercicio.getAno())) {
            throw new Conflito("A importação exige a abertura do primeiro exercício da empresa.");
        }
        if (lancamentoRepository.findByEstornoDeIdAndEmpresaId(aberturaId, empresaId).isPresent()) {
            throw new Conflito("Cancele o rascunho de estorno da abertura antes da importação.");
        }
        return abertura;
    }

    Map<UUID, BigDecimal> saldosDaAbertura(LancamentoContabil abertura) {
        Map<UUID, ApuracaoSaldos> apuracoes = new HashMap<>();
        for (DadosPartida partida : buscarPartidas(abertura)) {
            apuracoes.computeIfAbsent(partida.getContaContabilId(), id -> new ApuracaoSaldos(abertura.getData()))
                    .registrar(abertura.getData(), partida.getTipo(), partida.getValor());
        }
        return apuracoes.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
                item -> item.getValue().saldoAtual().valor()));
    }

    void validarDestinoOperacional(UUID empresaId, UUID usuarioId, UUID exercicioId, UUID periodoId, LocalDate data) {
        Usuario usuario = buscarUsuarioAtivo(usuarioId);
        Empresa empresa = buscarEmpresaAutorizada(empresaId, usuarioId);
        ExercicioContabil exercicio = buscarExercicio(empresaId, exercicioId);
        PeriodoContabil periodo = buscarPeriodo(empresaId, exercicioId, periodoId);
        bloquearEValidarDestino(exercicio, periodo, empresa, usuario, data);
        validarContinuidade(empresaId, exercicio);
        validarDataDaMigracao(empresaId, exercicioId, data);
    }

    private void bloquearEValidarDestino(
            ExercicioContabil exercicio, PeriodoContabil periodo, Empresa empresa, Usuario usuario, LocalDate data
    ) {
        bloquearEValidarDestino(exercicio, periodo, empresa, usuario, data, LockModeType.PESSIMISTIC_READ);
    }

    private void bloquearEValidarDestino(ExercicioContabil exercicio, PeriodoContabil periodo, Empresa empresa,
                                          Usuario usuario, LocalDate data, LockModeType bloqueioExercicio) {
        // Após os lançamentos: período, exercício, empresa, usuário, contas por ID e sequência.
        entityManager.refresh(periodo, LockModeType.PESSIMISTIC_READ);
        entityManager.refresh(exercicio, bloqueioExercicio);
        bloquearEValidarAutorizacao(empresa, usuario);
        validarCalendario(exercicio, periodo, data);
    }

    private void bloquearEValidarAutorizacao(Empresa empresa, Usuario usuario) {
        entityManager.refresh(empresa, LockModeType.PESSIMISTIC_READ);
        entityManager.refresh(usuario, LockModeType.PESSIMISTIC_READ);
        validarUsuarioAtivo(usuario);
        if (!empresa.getUsuario().getId().equals(usuario.getId())) {
            throw new RecursoIndisponivel("Empresa não encontrada ou não pertence ao usuário.");
        }
        validarEmpresaAtiva(empresa);
    }

    private void registrarConfirmacao(LancamentoContabil lancamento, Usuario usuario) {
        long numero = sequenciaRepository.alocarNumero(lancamento.getEmpresaId(), lancamento.getExercicioId())
                .orElseThrow(() -> new Conflito("A numeração contábil do exercício atingiu o limite."));
        // A mesma sequência de todas as confirmações decide qual operação escritura primeiro.
        if (lancamento.getOrigem() == OrigemLancamento.ABERTURA) {
            var anterior = aberturaAnteriorEstornada(lancamento.getEmpresaId(), lancamento.getExercicioId());
            if (numero != 1L && anterior.isEmpty())
                throw new Conflito("A abertura deve ser o primeiro lançamento escriturado no exercício.");
            if (anterior.isPresent()) {
                validarPoliticaAbertura(lancamento.getEmpresaId(), buscarExercicio(lancamento.getEmpresaId(), lancamento.getExercicioId()));
                var reversao = lancamentoRepository.findByEstornoDeIdAndEmpresaId(anterior.get(), lancamento.getEmpresaId())
                        .filter(l -> l.getStatus() == StatusLancamento.CONFIRMADO)
                        .orElseThrow(() -> new Conflito("Confirme o estorno da abertura antes da correção."));
                if (lancamento.getData().isBefore(reversao.getData()))
                    throw new Conflito("A nova abertura deve ter data igual ou posterior à data do estorno.");
            }
        }
        validarLimiteDaAbertura(lancamento);
        lancamento.confirmar(numero, usuario, OffsetDateTime.now());
        lancamentoRepository.flush();
    }

    void validarIntegralizacaoEstoque(UUID empresaId, LocalDate data) {
        UUID mercadorias = contaRepository.buscarContaDoModeloPadrao(empresaId, EstoqueService.MERCADORIAS)
                .orElseThrow(() -> new IllegalStateException("Conta do modelo padrão ausente no plano: " + EstoqueService.MERCADORIAS));
        var apuracao = new ApuracaoSaldos(data);
        for (var partida : partidaRepository.somarMigracaoDaContaAte(empresaId, mercadorias, data)) {
            apuracao.registrar(data, partida.getTipo(), partida.getValor());
        }
        BigDecimal abertura = apuracao.saldoAtual().valor();
        if (abertura.signum() > 0) {
            BigDecimal importado = movimentosEstoque.somarValorImportadoAte(empresaId, data);
            BigDecimal pendente = ConciliacaoOperacionalService.saldoPendenteDeImportacao(abertura, importado);
            if (pendente.signum() > 0) {
                throw new Conflito("Saldo inicial de Mercadorias pendente de importação: "
                        + pendente.toPlainString() + ". Importe os lotes da abertura antes de comprar ou vender.");
            }
        }
    }

    private void validarLimiteDaAbertura(LancamentoContabil lancamento) {
        if (lancamento.getOrigem() == OrigemLancamento.ABERTURA) {
            return;
        }
        // Em READ COMMITTED, esta instrução vê a abertura confirmada enquanto o UPSERT aguardava a sequência.
        // Com snapshot fixo, o PostgreSQL rejeita a atualização concorrente da sequência se ela mudou fora do snapshot.
        // ABERTURA identifica a migração na V6. O transporte futuro deve ter identificação própria.
        validarDataDaMigracao(lancamento.getEmpresaId(), lancamento.getExercicioId(), lancamento.getData());
    }

    private void validarDataDaMigracao(UUID empresaId, UUID exercicioId, LocalDate dataContabil) {
        lancamentoRepository.buscarDataAberturaMigracao(empresaId, exercicioId)
                .filter(dataContabil::isBefore)
                .ifPresent(data -> {
                    throw new Conflito("A data contábil não pode ser anterior à abertura de migração em " + data + ".");
                });
    }

    private void validarPoliticaAbertura(UUID empresaId, ExercicioContabil exercicio) {
        if (exercicioRepository.existsByEmpresaIdAndAnoLessThan(empresaId, exercicio.getAno())) {
            throw new Conflito("A abertura manual é permitida apenas no primeiro exercício da empresa.");
        }
        if (lancamentoRepository.existsByEmpresaIdAndExercicioIdAndOrigemAndStatusIn(
                empresaId, exercicio.getId(), OrigemLancamento.ABERTURA, Set.of(StatusLancamento.CONFIRMADO))) {
            throw new Conflito("O exercício já possui abertura escriturada. Estorne a abertura elegível antes de corrigir.");
        }
        if (aberturaAnteriorEstornada(empresaId, exercicio.getId()).isPresent()) return;
        if (lancamentoRepository.existsByEmpresaIdAndExercicioIdAndStatusIn(
                empresaId, exercicio.getId(), STATUS_ESCRITURADOS)) {
            throw new Conflito("O exercício já possui movimentos escriturados.");
        }
    }

    private java.util.Optional<UUID> aberturaAnteriorEstornada(UUID empresaId, UUID exercicioId) {
        return jdbc.query("""
                select id from lancamento_contabil where empresa_id=? and exercicio_id=?
                and origem='ABERTURA' and status='ESTORNADO' order by numero desc limit 1
                """, (rs, i) -> rs.getObject(1, UUID.class), empresaId, exercicioId).stream().findFirst();
    }

    private void validarPartidasParaConfirmacao(LancamentoContabil lancamento, List<DadosPartida> partidas) {
        if (partidas.size() < 2) {
            throw new Invariante("Um lançamento deve possuir pelo menos duas partidas para confirmação.");
        }
        Set<UUID> contas = new HashSet<>();
        BigDecimal debitos = BigDecimal.ZERO;
        BigDecimal creditos = BigDecimal.ZERO;
        for (DadosPartida partida : partidas) {
            contas.add(partida.getContaContabilId());
            BigDecimal valor = PartidaContabil.normalizarValor(partida.getValor());
            switch (partida.getTipo()) {
                case DEBITO -> debitos = debitos.add(valor);
                case CREDITO -> creditos = creditos.add(valor);
            }
        }
        if (debitos.compareTo(creditos) != 0) {
            throw new Invariante("Os totais de débito e crédito devem ser iguais.");
        }
        if (contaRepository.bloquearContasAptas(lancamento.getPlanoContasId(), contas).size() != contas.size()) {
            throw new Invariante("Todas as contas devem ser analíticas, ativas e do plano do lançamento.");
        }
    }

    private void validarCalendario(ExercicioContabil exercicio, PeriodoContabil periodo, LocalDate data) {
        if (exercicio.getStatus() != StatusExercicio.ABERTO) {
            throw new Conflito("O exercício deve estar aberto.");
        }
        if (periodo.getStatus() != StatusPeriodo.ABERTO) {
            throw new Conflito("O período deve estar aberto.");
        }
        if (data == null || data.isBefore(periodo.getDataInicio()) || data.isAfter(periodo.getDataFim())) {
            throw new RegraViolada("A data do lançamento deve estar dentro do período.");
        }
    }

    private ExercicioContabil buscarExercicio(UUID empresaId, UUID exercicioId) {
        return exercicioRepository.findByIdAndEmpresaId(exercicioId, empresaId)
                .orElseThrow(() -> new RecursoIndisponivel("Exercício não encontrado na empresa."));
    }

    private PeriodoContabil buscarPeriodo(UUID empresaId, UUID exercicioId, UUID periodoId) {
        return periodoRepository.findByIdAndEmpresaIdAndExercicioId(periodoId, empresaId, exercicioId)
                .orElseThrow(() -> new RecursoIndisponivel("Período não encontrado no exercício da empresa."));
    }

    private Usuario buscarUsuarioAtivo(UUID usuarioId) {
        if (usuarioId == null) {
            throw new RegraViolada("O usuário deve ser informado.");
        }
        Usuario usuario = usuarioRepository.findById(usuarioId)
                .orElseThrow(() -> new RegraViolada("Usuário não encontrado."));
        validarUsuarioAtivo(usuario);
        return usuario;
    }

    private void validarUsuarioAtivo(Usuario usuario) {
        if (!usuario.isAtivo()) {
            throw new IllegalStateException("O usuário deve estar ativo.");
        }
    }

    private Empresa buscarEmpresaAutorizada(UUID empresaId, UUID usuarioId) {
        Empresa empresa = empresaRepository.findByIdAndUsuarioId(empresaId, usuarioId)
                .orElseThrow(() -> new RecursoIndisponivel("Empresa não encontrada ou não pertence ao usuário."));
        validarEmpresaAtiva(empresa);
        return empresa;
    }

    private void validarEmpresaAtiva(Empresa empresa) {
        if (!empresa.isAtiva() || empresa.getArquivadaEm() != null) {
            throw new Conflito("A empresa deve estar ativa e não arquivada.");
        }
    }

    private LancamentoContabil bloquearRascunhoAutorizado(UUID empresaId, UUID usuarioId, UUID lancamentoId) {
        Usuario usuario = buscarUsuarioAtivo(usuarioId);
        Empresa empresa = buscarEmpresaAutorizada(empresaId, usuarioId);
        LancamentoContabil lancamento = bloquearLancamentoAtualizado(empresaId, lancamentoId);
        bloquearEValidarAutorizacao(empresa, usuario);
        validarRascunho(lancamento, "Somente lançamentos em rascunho podem ter partidas alteradas.");
        if (lancamento.getOrigem() == OrigemLancamento.ESTORNO) {
            throw new Conflito("As partidas de um estorno são geradas automaticamente.");
        }
        if (lancamento.getOrigem() == OrigemLancamento.ENCERRAMENTO) {
            throw new Conflito("As partidas do encerramento são geradas automaticamente.");
        }
        return lancamento;
    }

    private LancamentoContabil bloquearLancamentoAtualizado(UUID empresaId, UUID lancamentoId) {
        LancamentoContabil lancamento = buscarParaAlteracao(empresaId, lancamentoId);
        entityManager.flush();
        entityManager.refresh(lancamento, LockModeType.PESSIMISTIC_WRITE);
        return lancamento;
    }

    private LancamentoContabil buscarParaAlteracao(UUID empresaId, UUID lancamentoId) {
        return lancamentoRepository.buscarParaAlteracao(lancamentoId, empresaId)
                .orElseThrow(() -> new RecursoIndisponivel("Lançamento não encontrado na empresa."));
    }

    private void validarRascunho(LancamentoContabil lancamento, String mensagem) {
        if (lancamento.getStatus() != StatusLancamento.RASCUNHO) {
            throw new Conflito(mensagem);
        }
    }

    private record EstornoBloqueado(LancamentoContabil original, LancamentoContabil estorno) { }

    record EstornoOperacional(LancamentoContabil original, ExercicioContabil exercicio, PeriodoContabil periodo,
                              Usuario usuario, LocalDate data) { }

    private record ChavePartida(UUID contaId, TipoPartida tipo, BigDecimal valor) { }
}
