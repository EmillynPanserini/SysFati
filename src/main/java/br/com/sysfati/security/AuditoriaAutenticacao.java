package br.com.sysfati.security;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
class AuditoriaAutenticacao {

    enum Acao {
        CADASTRAR_USUARIO, LOGIN_SUCESSO, LOGIN_REJEITADO, LOGOUT, ALTERAR_SENHA
    }

    private final JdbcTemplate jdbc;

    AuditoriaAutenticacao(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void registrar(Acao acao, UUID usuarioId) {
        jdbc.update("""
                insert into auditoria_evento (usuario_id, entidade, entidade_id, acao)
                values (?, 'USUARIO', ?, ?)
                """, usuarioId, usuarioId, acao.name());
    }
}
