package br.com.sysfati.application.contabil.service;

import br.com.sysfati.application.contabil.dto.HistoricoLancamentos;
import br.com.sysfati.application.contabil.dto.LivroDiario;
import br.com.sysfati.application.contabil.dto.LancamentoConsultado.Detalhe;
import br.com.sysfati.application.contabil.dto.LancamentoConsultado.Partida;
import br.com.sysfati.application.contabil.dto.LancamentoConsultado.Resumo;
import br.com.sysfati.application.contabil.dto.Pagina;
import br.com.sysfati.domain.contabil.entity.Empresa;
import br.com.sysfati.domain.contabil.enums.StatusLancamento;
import br.com.sysfati.domain.contabil.ErroContabil.RecursoIndisponivel;
import br.com.sysfati.domain.contabil.repository.LancamentoContabilRepository;
import br.com.sysfati.domain.contabil.repository.PartidaContabilRepository;
import br.com.sysfati.domain.contabil.repository.PeriodoContabilRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class LancamentoConsultaService {

    private final ConsultaContabil acesso;
    private final PeriodoContabilRepository periodos;
    private final LancamentoContabilRepository lancamentos;
    private final PartidaContabilRepository partidas;

    public Pagina<Resumo> listar(UUID empresaId, UUID usuarioId, UUID exercicioId, UUID periodoId,
                                 StatusLancamento status, LocalDate inicio, LocalDate fim, Pageable pagina) {
        autorizarHistorico(empresaId, usuarioId);
        var exercicio = acesso.exercicioDaEmpresa(empresaId, exercicioId);
        if (periodoId != null && !periodos.existsByIdAndEmpresaIdAndExercicioId(periodoId, empresaId, exercicioId)) {
            throw new RecursoIndisponivel("Competência não encontrada no exercício da empresa.");
        }
        LocalDate de = inicio == null ? exercicio.getDataInicio() : inicio;
        LocalDate ate = fim == null ? exercicio.getDataFim() : fim;
        ConsultaContabil.validarIntervalo(exercicio, de, ate);

        return Pagina.de(lancamentos.listar(empresaId, exercicioId, periodoId, status, de, ate, pagina)
                .map(Resumo::de));
    }

    public Detalhe consultar(UUID empresaId, UUID usuarioId, UUID lancamentoId) {
        autorizarHistorico(empresaId, usuarioId);
        var lancamento = lancamentos.findByIdAndEmpresaId(lancamentoId, empresaId)
                .orElseThrow(() -> new RecursoIndisponivel("Lançamento não encontrado na empresa."));
        var itens = partidas.findAllProjetadasByLancamentoIdOrderByIdAsc(lancamentoId).stream()
                .map(partida -> new Partida(partida.getId(), partida.getContaContabilId(), partida.getTipo(),
                        partida.getValor(), partida.getHistorico()))
                .toList();
        return new Detalhe(Resumo.de(lancamento), itens);
    }

    public HistoricoLancamentos historicoIntegral(UUID empresaId, UUID usuarioId, UUID exercicioId,
                                                  LocalDate inicio, LocalDate fim) {
        var empresa = autorizarHistorico(empresaId, usuarioId);
        var exercicio = acesso.exercicioDaEmpresa(empresaId, exercicioId);
        LocalDate de = inicio == null ? exercicio.getDataInicio() : inicio;
        LocalDate ate = fim == null ? exercicio.getDataFim() : fim;
        ConsultaContabil.validarIntervalo(exercicio, de, ate);

        var porLancamento = new HashMap<UUID, List<LivroDiario.Partida>>();
        for (var p : partidas.listarHistorico(empresaId, exercicioId, de, ate)) {
            porLancamento.computeIfAbsent(p.getLancamentoId(), id -> new ArrayList<>())
                    .add(new LivroDiario.Partida(p.getId(), p.getContaId(), p.getCodigoConta(), p.getNomeConta(),
                            p.getTipo(), p.getValor(), p.getHistorico()));
        }
        var registros = lancamentos.listarHistorico(empresaId, exercicioId, de, ate).stream()
                .map(l -> new HistoricoLancamentos.Registro(
                        new Resumo(l.getId(), empresaId, l.getExercicioId(), l.getPeriodoId(),
                                l.getData(), l.getNumero(), l.getOrigem(), l.getStatus(), l.getHistorico(), l.getEstornoDeId()),
                        l.getMes(), l.getConfirmadoEm(), l.getConfirmadoPorId(),
                        List.copyOf(porLancamento.getOrDefault(l.getId(), List.of()))))
                .toList();
        return new HistoricoLancamentos(new LivroDiario.Empresa(empresaId, empresa.getRazaoSocial(), empresa.getCnpj()),
                new LivroDiario.Exercicio(exercicioId, exercicio.getAno(), exercicio.getDataInicio(), exercicio.getDataFim()),
                de, ate, registros);
    }

    private Empresa autorizarHistorico(UUID empresaId, UUID usuarioId) {
        acesso.usuarioAtivo(usuarioId);
        var empresa = acesso.empresaDoUsuario(empresaId, usuarioId);
        if (empresa.getArquivadaEm() == null) {
            acesso.validarEmpresaAtiva(empresa);
        }
        return empresa;
    }
}
