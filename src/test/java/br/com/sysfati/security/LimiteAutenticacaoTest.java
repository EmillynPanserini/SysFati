package br.com.sysfati.security;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static br.com.sysfati.security.LimiteAutenticacao.Rota.LOGIN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LimiteAutenticacaoTest {

    private final AtomicLong relogio = new AtomicLong();
    private final LimiteAutenticacao limite = new LimiteAutenticacao(
            new ConfiguracaoLimitesAutenticacao(60, 120, 2, 60, 240, 600, 1, 16_384), relogio::get);

    @Test
    void reservaFalhasConcorrentesEConservaReservasNaViradaDaJanela() throws Exception {
        var primeira = limite.reservarLogin("aluno@sysfati.test", "origem");
        var segunda = limite.reservarLogin("aluno@sysfati.test", "origem");
        try (var threads = Executors.newSingleThreadExecutor()) {
            threads.submit(() -> excedeComEspera(
                    () -> limite.reservarLogin("aluno@sysfati.test", "origem"), "1")).get(5, TimeUnit.SECONDS);
            relogio.addAndGet(LimiteAutenticacao.MINUTO);
            threads.submit(() -> excedeComEspera(
                    () -> limite.reservarLogin("aluno@sysfati.test", "origem"), "1")).get(5, TimeUnit.SECONDS);
        }
        try (primeira; segunda) {
            primeira.falha();
            segunda.falha();
        }
        excedeComEspera(() -> limite.reservarLogin("aluno@sysfati.test", "origem"), "60");
        relogio.addAndGet(LimiteAutenticacao.MINUTO);
        try (var tentativa = limite.reservarLogin("aluno@sysfati.test", "origem")) {
            tentativa.sucesso();
        }
    }

    @Test
    void limitaProcessamentoSimultaneoSemFilaELiberaCapacidadeAteEmFalha() throws Exception {
        var adquiriu = new CountDownLatch(1);
        var liberar = new CountDownLatch(1);

        try (var threads = Executors.newSingleThreadExecutor()) {
            var primeira = threads.submit(() -> {
                try (var processamento = limite.reservarProcessamento()) {
                    adquiriu.countDown();
                    return liberar.await(5, TimeUnit.SECONDS);
                }
            });
            try {
                assertThat(adquiriu.await(5, TimeUnit.SECONDS)).isTrue();
                excedeComEspera(limite::reservarProcessamento, "1");
            } finally {
                liberar.countDown();
            }
            assertThat(primeira.get(5, TimeUnit.SECONDS)).isTrue();
        }
        assertThatThrownBy(() -> {
            try (var processamento = limite.reservarProcessamento()) {
                throw new IllegalStateException("Falha na operação.");
            }
        }).isInstanceOf(IllegalStateException.class);
        try (var processamento = limite.reservarProcessamento()) {
            assertThat(processamento).isNotNull();
        }
    }

    @Test
    void limitaMapasIndependentesERecuperaEspacoAposExpiracao() {
        for (int i = 0; i < 1024; i++) {
            limite.contabilizar(LOGIN, "origem-" + i);
        }
        excedeComEspera(() -> limite.contabilizar(LOGIN, "origem-nova"), "60");
        for (int i = 0; i < 3072; i++) {
            try (var tentativa = limite.reservarLogin("aluno-" + i + "@sysfati.test", "origem")) {
                tentativa.falha();
            }
        }
        excedeComEspera(() -> limite.reservarLogin("novo@sysfati.test", "origem"), "60");
        limite.contabilizar(LOGIN, "origem-0");
        relogio.addAndGet(LimiteAutenticacao.MINUTO);
        limite.contabilizar(LOGIN, "origem-nova");
        try (var tentativa = limite.reservarLogin("novo@sysfati.test", "origem")) {
            tentativa.sucesso();
        }
    }

    private static void excedeComEspera(Runnable chamada, String segundos) {
        assertThatThrownBy(chamada::run).isInstanceOfSatisfying(LimiteAutenticacao.Excedido.class,
                excesso -> assertThat(excesso.retryAfter()).isEqualTo(segundos));
    }
}
