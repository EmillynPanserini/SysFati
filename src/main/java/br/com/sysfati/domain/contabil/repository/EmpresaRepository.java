
package br.com.sysfati.domain.contabil.repository;

import br.com.sysfati.domain.contabil.entity.Empresa;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EmpresaRepository extends JpaRepository<Empresa, UUID> {

    Slice<Empresa> findAllByUsuarioIdOrderByRazaoSocialAscIdAsc(UUID usuarioId, Pageable pagina);

    Optional<Empresa> findByIdAndUsuarioId(UUID empresaId, UUID usuarioId);

    List<Empresa> findAllByUsuarioIdOrderByRazaoSocialAscIdAsc(UUID usuarioId);
}
