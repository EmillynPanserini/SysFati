package br.com.sysfati;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestDatabaseGuardTest {
    private static final String URL = "jdbc:postgresql://127.0.0.1:18473/sysfati_test";

    @Test
    void aceitaSomenteConfiguracaoAutorizada() {
        assertThatCode(() -> TestDatabaseGuard.validate(URL, "sysfati_teste")).doesNotThrowAnyException();
        // Qualquer banco fora da autorização é recusado, inclusive nomes sem relação com projetos conhecidos.
        for (String banco : new String[]{"sysfati", "sysfati_local", "sysfati_e2e", "postgres", "producao", "qualquer_outro"})
            recusa(() -> TestDatabaseGuard.validate("jdbc:postgresql://127.0.0.1:5432/" + banco, "sysfati_teste"));
        recusa(() -> TestDatabaseGuard.validate(URL, "postgres"));
        recusa(() -> TestDatabaseGuard.validate(URL, "sysfati_app"));
        recusa(() -> TestDatabaseGuard.validate("jdbc:postgresql://outro-servidor/sysfati_test", "sysfati_teste"));
        recusa(() -> TestDatabaseGuard.validate("jdbc:postgresql://10.0.0.5:5432/sysfati_test", "sysfati_teste"));
        recusa(() -> TestDatabaseGuard.validate("jdbc:postgresql://127.0.0.1,outro:5432/sysfati_test", "sysfati_teste"));
        recusa(() -> TestDatabaseGuard.validate("jdbc:h2:mem:sysfati_test", "sysfati_teste"));
        recusa(() -> TestDatabaseGuard.validate(URL, "sysfati_test_runner")); // administrador da instância isolada
        recusa(() -> TestDatabaseGuard.validate("", ""));
    }

    @Test
    void confereODestinoEfetivamenteConectado() {
        assertThatCode(() -> TestDatabaseGuard.validateConnected("sysfati_test", "sysfati_teste", "127.0.0.1"))
                .doesNotThrowAnyException();
        assertThatCode(() -> TestDatabaseGuard.validateConnected("sysfati_test", "sysfati_teste", null))
                .doesNotThrowAnyException();
        // A URL pode parecer correta e ainda assim chegar a outro banco (proxy, serviço, pgbouncer, alias de host).
        recusa(() -> TestDatabaseGuard.validateConnected("sysfati_local", "sysfati_teste", "127.0.0.1"));
        recusa(() -> TestDatabaseGuard.validateConnected("sysfati_test", "postgres", "127.0.0.1"));
        recusa(() -> TestDatabaseGuard.validateConnected("sysfati_test", "sysfati_test_runner", "127.0.0.1"));
        recusa(() -> TestDatabaseGuard.validateConnected("sysfati_test", "sysfati_teste", "192.168.0.10"));
    }

    private static void recusa(org.assertj.core.api.ThrowableAssert.ThrowingCallable chamada) {
        assertThatThrownBy(chamada).isInstanceOf(IllegalStateException.class);
    }
}
