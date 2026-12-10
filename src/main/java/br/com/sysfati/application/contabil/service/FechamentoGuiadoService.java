package br.com.sysfati.application.contabil.service;

import br.com.sysfati.application.contabil.dto.Balancete;
import br.com.sysfati.application.contabil.dto.Dre;
import br.com.sysfati.domain.contabil.enums.StatusExercicio;
import br.com.sysfati.domain.contabil.enums.StatusPeriodo;
import br.com.sysfati.domain.contabil.ErroContabil.Conflito;
import br.com.sysfati.domain.contabil.repository.ExercicioContabilRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
@RequiredArgsConstructor
public class FechamentoGuiadoService {
    private final ConsultaContabil acesso;
    private final CalendarioContabilService calendario;
    private final FechamentoContabilService fechamento;
    private final BalanceteService balancete;
    private final DreService dre;
    private final ExercicioContabilRepository exercicios;
    private final JdbcTemplate jdbc;
    public record Conferencia(Balancete balancete, Dre dre, List<String> pendencias) {}
    public record Concluido(UUID exercicioOrigemId, UUID exercicioDestinoId) {}

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Conferencia conferir(UUID empresa, UUID usuario, UUID exercicio) {
        acesso.usuarioAtivo(usuario); acesso.empresaDoUsuario(empresa, usuario);
        var ano = acesso.exercicioDaEmpresa(empresa, exercicio);
        var pendencias = new ArrayList<String>();
        if (ano.getStatus() != StatusExercicio.ABERTO) pendencias.add("Exercício já encerrado.");
        if (Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from lancamento_contabil where exercicio_id=? and status='RASCUNHO')", Boolean.class, exercicio)))
            pendencias.add("Há rascunhos. Confirme ou cancele os rascunhos antes do fechamento.");
        if (ano.getExercicioOrigemId() == null && exercicios.existsByEmpresaIdAndAnoLessThan(empresa, ano.getAno()))
            pendencias.add("Conclua a continuidade do exercício anterior.");
        var apurado = balancete.emitir(empresa, usuario, exercicio, ano.getDataInicio(), ano.getDataFim());
        if (ano.getStatus() == StatusExercicio.ABERTO)
            pendencias.addAll(fechamento.preverImpedimentos(empresa, usuario, ano, apurado));
        return new Conferencia(apurado,
                dre.emitir(empresa, usuario, exercicio, ano.getDataInicio(), ano.getDataFim()), pendencias);
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Concluido confirmar(UUID empresa, UUID usuario, UUID exercicio) {
        acesso.usuarioAtivo(usuario); acesso.empresaDoUsuario(empresa, usuario);
        calendario.bloquearOrdemAnual(empresa);
        var competencias = calendario.bloquearPeriodos(empresa, exercicio);
        var ano = acesso.exercicioDaEmpresa(empresa, exercicio);
        if (ano.getStatus() == StatusExercicio.ENCERRADO) {
            var destino = exercicios.findByEmpresaIdAndAno(empresa, (short)(ano.getAno()+1))
                    .filter(e -> exercicio.equals(e.getExercicioOrigemId()))
                    .orElseThrow(() -> new Conflito("Exercício encerrado sem continuidade disponível."));
            return new Concluido(exercicio, destino.getId());
        }
        // One outer transaction: any later failure rolls back all month closures as well.
        for (var periodo : competencias)
            if (periodo.getMes() != 12 && periodo.getStatus() == StatusPeriodo.ABERTO)
                fechamento.encerrarPeriodo(empresa, usuario, exercicio, periodo.getId());
        var resultado = fechamento.encerrarExercicio(empresa, usuario, exercicio);
        return new Concluido(exercicio, resultado.exercicioDestinoId());
    }
}
