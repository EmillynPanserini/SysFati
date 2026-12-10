
package br.com.sysfati.domain.contabil.repository;

import br.com.sysfati.domain.contabil.entity.LancamentoContabil;
import br.com.sysfati.domain.contabil.enums.OrigemLancamento;
import br.com.sysfati.domain.contabil.enums.StatusLancamento;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LancamentoContabilRepository
        extends JpaRepository<LancamentoContabil, UUID> {

    @Query("""
            select l from LancamentoContabil l
            where l.empresaId = :empresaId and l.exercicioId = :exercicioId
              and l.periodoId = coalesce(:periodoId, l.periodoId)
              and l.status = coalesce(:status, l.status)
              and l.data between :inicio and :fim
            order by l.data desc, l.numero desc nulls last, l.id desc
            """)
    Slice<LancamentoContabil> listar(UUID empresaId, UUID exercicioId, UUID periodoId,
                                    StatusLancamento status, LocalDate inicio, LocalDate fim, Pageable pagina);

    @Query("""
            select l.id as id, l.exercicioId as exercicioId, l.periodoId as periodoId,
                   l.data as data, l.numero as numero, l.origem as origem, l.status as status,
                   l.historico as historico, l.estornoDeId as estornoDeId, p.mes as mes,
                   l.confirmadoEm as confirmadoEm, u.id as confirmadoPorId
              from LancamentoContabil l join l.periodo p left join l.confirmadoPor u
             where l.empresaId = :empresaId and l.exercicioId = :exercicioId
               and l.data between :inicio and :fim
             order by l.data, l.numero asc nulls last, l.id
            """)
    List<RegistroHistorico> listarHistorico(UUID empresaId, UUID exercicioId, LocalDate inicio, LocalDate fim);

    interface RegistroHistorico {
        UUID getId();
        UUID getExercicioId();
        UUID getPeriodoId();
        LocalDate getData();
        Long getNumero();
        OrigemLancamento getOrigem();
        StatusLancamento getStatus();
        String getHistorico();
        UUID getEstornoDeId();
        short getMes();
        OffsetDateTime getConfirmadoEm();
        UUID getConfirmadoPorId();
    }

    Optional<LancamentoContabil> findByIdAndEmpresaId(
            UUID id,
            UUID empresaId
    );

    List<LancamentoContabil>
    findAllByEmpresaIdAndExercicioIdOrderByDataAscNumeroAsc(
            UUID empresaId,
            UUID exercicioId
    );

    List<LancamentoContabil>
    findAllByEmpresaIdAndExercicioIdAndPeriodoIdOrderByDataAscNumeroAsc(
            UUID empresaId,
            UUID exercicioId,
            UUID periodoId
    );

    Optional<LancamentoContabil>
    findByIdAndEmpresaIdAndStatus(
            UUID id,
            UUID empresaId,
            StatusLancamento status
    );

    boolean existsByEmpresaIdAndExercicioIdAndNumero(
            UUID empresaId,
            UUID exercicioId,
            Long numero
    );

    boolean existsByEmpresaIdAndExercicioIdAndOrigemAndStatusIn(
            UUID empresaId, UUID exercicioId, OrigemLancamento origem, Collection<StatusLancamento> status
    );

    boolean existsByEmpresaIdAndExercicioIdAndStatusIn(
            UUID empresaId, UUID exercicioId, Collection<StatusLancamento> status
    );

    boolean existsByEmpresaIdAndExercicioIdAndStatus(UUID empresaId, UUID exercicioId, StatusLancamento status);

    boolean existsByEmpresaIdAndExercicioIdAndPeriodoIdAndStatus(
            UUID empresaId, UUID exercicioId, UUID periodoId, StatusLancamento status
    );

    @Query("""
            select min(l.data) from LancamentoContabil l
            where l.empresaId = :empresaId and l.exercicioId = :exercicioId
              and l.origem = br.com.sysfati.domain.contabil.enums.OrigemLancamento.ABERTURA
              and l.exercicio.exercicioOrigemId is null
              and l.status in (br.com.sysfati.domain.contabil.enums.StatusLancamento.CONFIRMADO,
                               br.com.sysfati.domain.contabil.enums.StatusLancamento.ESTORNADO)
            """)
    Optional<LocalDate> buscarDataAberturaMigracao(
            @Param("empresaId") UUID empresaId, @Param("exercicioId") UUID exercicioId
    );

    Optional<LancamentoContabil>
    findByEstornoDeIdAndEmpresaId(
            UUID estornoDeId,
            UUID empresaId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
    SELECT l
    FROM LancamentoContabil l
    WHERE l.id = :id
      AND l.empresaId = :empresaId
""")
    Optional<LancamentoContabil> buscarParaAlteracao(
            @Param("id") UUID id,
            @Param("empresaId") UUID empresaId
    );
}
