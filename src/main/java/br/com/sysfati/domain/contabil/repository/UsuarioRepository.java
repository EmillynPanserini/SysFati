
package br.com.sysfati.domain.contabil.repository;

import br.com.sysfati.domain.contabil.entity.Usuario;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;
import java.util.UUID;

public interface UsuarioRepository extends JpaRepository<Usuario, UUID> {

    @Query("select u from Usuario u where lower(u.email) = :email")
    Optional<Usuario> buscarPorEmailNormalizado(String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from Usuario u where u.id = :id")
    Optional<Usuario> bloquearPorId(UUID id);

    @Modifying
    @Query(value = """
            insert into usuario (id, nome, email, senha_hash)
            values (:id, :nome, :email, :hash)
            on conflict (lower(email)) do nothing
            """, nativeQuery = true)
    int cadastrar(UUID id, String nome, String email, String hash);
}
