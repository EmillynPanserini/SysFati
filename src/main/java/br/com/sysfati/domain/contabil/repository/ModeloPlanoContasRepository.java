package br.com.sysfati.domain.contabil.repository;

import br.com.sysfati.domain.contabil.entity.ModeloPlanoContas;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ModeloPlanoContasRepository
        extends JpaRepository<ModeloPlanoContas, Integer> {

    List<ModeloPlanoContas> findAllByAtivoTrue();
}
