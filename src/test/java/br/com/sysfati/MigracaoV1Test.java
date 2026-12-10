package br.com.sysfati;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Histórico próprio do SysFati: instalação nova somente pela V1 e validação do Flyway contra migrations
 * ausentes, modificadas ou de outro histórico. Cada caso usa um schema temporário.
 */
@SpringBootTest
@ActiveProfiles("test")
class MigracaoV1Test {

    @Autowired private DataSource dataSource;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private Flyway flywayDaAplicacao;

    private Flyway flyway(String schema) {
        // Mesma configuração Flyway da aplicação (inclusive a validação estrita), num schema temporário.
        return Flyway.configure().configuration(flywayDaAplicacao.getConfiguration()).dataSource(dataSource)
                .schemas(schema).defaultSchema(schema).load();
    }

    private void comSchemaEmV1(Consumer<String> teste) {
        String schema = "sysfati_v1_" + UUID.randomUUID().toString().replace("-", "");
        try {
            flyway(schema).migrate();
            teste.accept(schema);
        } finally {
            jdbc.execute("drop schema if exists " + schema + " cascade");
        }
    }

    @Test
    void instalacaoNovaUsaSomenteAV1() {
        assertThat(flywayDaAplicacao.getConfiguration().getIgnoreMigrationPatterns()).isEmpty();
        comSchemaEmV1(schema -> {
            assertThat(jdbc.queryForList("select version || ':' || description || ':' || success from " + schema
                    + ".flyway_schema_history where version is not null order by installed_rank", String.class))
                    .containsExactly("1:sysfati schema inicial:true");
            assertThat(jdbc.queryForObject("select count(*) from " + schema + ".modelo_conta_contabil", Long.class))
                    .isPositive();
            assertThat(jdbc.queryForObject("""
                    select count(*) from information_schema.columns where table_schema = ? and column_name ilike '%lex%'
                    """, Long.class, schema)).isZero();
            assertThat(jdbc.queryForObject("""
                    select count(*) from pg_proc p join pg_namespace n on n.oid = p.pronamespace
                    where n.nspname = ? and (p.proname ilike '%lex%' or p.prosrc ilike '%lex:%')
                    """, Long.class, schema)).isZero();
            flyway(schema).validate();
        });
    }

    @Test
    void detectaMigrationAplicadaAusenteNoProjeto() {
        comSchemaEmV1(schema -> {
            jdbc.update("insert into " + schema + ".flyway_schema_history (installed_rank, version, description, type,"
                    + " script, checksum, installed_by, execution_time, success) values (2, '2', 'futura', 'SQL',"
                    + " 'V2__futura.sql', 1, current_user, 0, true)");
            assertThatThrownBy(() -> flyway(schema).validate()).isInstanceOf(FlywayException.class)
                    .hasMessageContaining("2");
            assertThatThrownBy(() -> flyway(schema).migrate()).isInstanceOf(FlywayException.class);
        });
    }

    @Test
    void detectaMigrationAplicadaModificada() {
        comSchemaEmV1(schema -> {
            jdbc.update("update " + schema + ".flyway_schema_history set checksum = checksum + 1 where version = '1'");
            assertThatThrownBy(() -> flyway(schema).validate()).isInstanceOf(FlywayException.class)
                    .hasMessageContaining("checksum");
            assertThatThrownBy(() -> flyway(schema).migrate()).isInstanceOf(FlywayException.class);
        });
    }

    @Test
    void recusaBancoComHistoricoAnteriorAoDoSysFati() {
        comSchemaEmV1(schema -> {
            // Bancos do histórico anterior (V1 a V22) têm outra V1; a aplicação não pode iniciar sobre eles.
            jdbc.update("update " + schema + ".flyway_schema_history set description = 'historico anterior',"
                    + " script = 'V1__historico_anterior.sql', checksum = 123 where version = '1'");
            jdbc.update("insert into " + schema + ".flyway_schema_history (installed_rank, version, description, type,"
                    + " script, checksum, installed_by, execution_time, success) values (2, '22', 'historico anterior',"
                    + " 'SQL', 'V22__historico_anterior.sql', 1, current_user, 0, true)");
            assertThatThrownBy(() -> flyway(schema).validate()).isInstanceOf(FlywayException.class);
            assertThatThrownBy(() -> flyway(schema).migrate()).isInstanceOf(FlywayException.class);
        });
    }
}
