package br.com.sysfati;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import javax.sql.DataSource;
import java.net.URI;
import java.sql.SQLException;
import java.util.Set;

/**
 * Protege os testes Spring por autorização explícita, não por lista de nomes proibidos: só o banco
 * {@code sysfati_test}, com o papel restrito {@code sysfati_teste} (sem SUPERUSER, CREATEDB, CREATEROLE, REPLICATION e
 * BYPASSRLS), em servidor de loopback, é aceito. O superusuário da instância isolada só prepara o ambiente
 * ({@code scripts/preparar-banco-teste.ps1}) e nunca é a identidade dos testes. Qualquer outro banco, papel ou host é recusado, seja qual for o nome. A verificação ocorre duas vezes antes das migrations:
 * <ol>
 *   <li>sobre a configuração ({@code spring.datasource.*}), antes de criar o DataSource; configuração ausente falha;</li>
 *   <li>sobre o destino efetivamente conectado ({@code current_database()}, {@code current_user} e endereço do
 *   servidor) e sobre os atributos do papel conectado, quando o DataSource é criado e antes do Flyway, para não
 *   confiar só no texto da URL.</li>
 * </ol>
 * Schemas temporários criados pelos testes ficam dentro do banco autorizado.
 */
@Configuration(proxyBeanMethods = false)
@Profile("test")
class TestDatabaseGuard {
    static final String BANCO = "sysfati_test";
    static final String PAPEL = "sysfati_teste";
    private static final Set<String> HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");
    private static final Set<String> ENDERECOS = Set.of("127.0.0.1", "::1");

    @Bean
    static BeanFactoryPostProcessor requireIsolatedTestDatabase(Environment environment) {
        validate(environment.getRequiredProperty("spring.datasource.url"),
                environment.getRequiredProperty("spring.datasource.username"));
        return factory -> {};
    }

    @Bean
    static BeanPostProcessor requireConnectedTestDatabase() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String name) {
                if (bean instanceof DataSource dataSource) validateConnected(dataSource);
                return bean;
            }
        };
    }

    static void validate(String url, String username) {
        boolean safe = false;
        try {
            if (url.startsWith("jdbc:postgresql://")) {
                var uri = URI.create(url.substring(5));
                safe = ("/" + BANCO).equals(uri.getPath()) && PAPEL.equals(username) && uri.getHost() != null && HOSTS.contains(uri.getHost());
            }
        } catch (IllegalArgumentException ignored) { }
        if (!safe) throw recusa("configuração");
    }

    static void validateConnected(DataSource dataSource) {
        try (var conexao = dataSource.getConnection(); var consulta = conexao.createStatement();
             var linha = consulta.executeQuery("""
                     select current_database(), current_user, host(inet_server_addr()),
                            r.rolsuper or r.rolcreatedb or r.rolcreaterole or r.rolreplication or r.rolbypassrls
                     from pg_roles r where r.rolname = current_user""")) {
            if (!linha.next()) throw recusa("destino conectado");
            validateConnected(linha.getString(1), linha.getString(2), linha.getString(3));
            if (linha.getBoolean(4)) throw recusa("papel com privilégios administrativos");
        } catch (SQLException ex) {
            throw new IllegalStateException("Não foi possível conferir o banco de testes conectado.", ex);
        }
    }

    /** Endereço nulo indica socket local do próprio servidor. */
    static void validateConnected(String banco, String papel, String endereco) {
        if (!BANCO.equals(banco) || !PAPEL.equals(papel) || (endereco != null && !ENDERECOS.contains(endereco)))
            throw recusa("destino conectado");
    }

    private static IllegalStateException recusa(String origem) {
        return new IllegalStateException("Testes exigem o banco local " + BANCO + " e o papel " + PAPEL
                + "; " + origem + " recusado(a) antes das migrations.");
    }
}
