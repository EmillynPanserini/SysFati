package br.com.sysfati.domain.contabil.repository;

import br.com.sysfati.domain.contabil.entity.ExercicioContabil;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ExercicioContabilRepository
        extends JpaRepository<ExercicioContabil, UUID> {

    boolean existsByEmpresaIdAndAnoLessThan(UUID empresaId, Short ano);

    Optional<ExercicioContabil> findByEmpresaIdAndAno(UUID empresaId, Short ano);

    Slice<ExercicioContabil> findAllByEmpresaIdOrderByAno(UUID empresaId, Pageable pagina);

    List<ExercicioContabil> findAllByEmpresaIdAndAnoBetweenOrderByAno(UUID empresaId, Short inicio, Short fim);

    Optional<ExercicioContabil> findByIdAndEmpresaId(
            UUID id,
            UUID empresaId
    );
}
