package br.com.sysfati.demo;

import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Verificação de saúde para a hospedagem (perfil {@code demo}). Responde só {@code {"status":"UP"}}: sem versão,
 * banco, memória, exceções ou qualquer outro detalhe interno.
 * <p>
 * Não consulta o banco de propósito: as verificações periódicas da hospedagem manteriam o PostgreSQL do plano
 * gratuito sempre ativo e consumiriam as horas de computação. O banco já é validado na inicialização (Flyway e
 * Hibernate {@code validate}); sem ele a aplicação não sobe e a verificação falha.
 */
@RestController
@Profile("demo")
public class SaudeDemonstracao {

    public static final String CAMINHO = "/api/v1/saude";

    @GetMapping(CAMINHO)
    ResponseEntity<Map<String, String>> verificar() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("status", "UP"));
    }
}
