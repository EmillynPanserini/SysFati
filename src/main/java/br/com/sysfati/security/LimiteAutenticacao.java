package br.com.sysfati.security;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

@Component
final class LimiteAutenticacao {

    static final long MINUTO = TimeUnit.MINUTES.toNanos(1);
    private static final int MAX_ORIGENS = 1024;
    private static final int MAX_IDENTIFICADORES = 3072;

    enum Rota { VOLUME_POST, CSRF, CADASTRO, LOGIN, SENHA }

    private final ConfiguracaoLimitesAutenticacao config;
    private final LongSupplier relogioAutenticacao;
    private final Semaphore processamento;
    private final Map<Origem, Janela> origens = new HashMap<>();
    private final Map<Identificador, Janela> identificadores = new HashMap<>();
    private long ultimaLimpeza;

    LimiteAutenticacao(ConfiguracaoLimitesAutenticacao config, LongSupplier relogioAutenticacao) {
        this.config = config;
        this.relogioAutenticacao = relogioAutenticacao;
        processamento = new Semaphore(config.operacoesSimultaneas());
        ultimaLimpeza = relogioAutenticacao.getAsLong();
    }

    synchronized void contabilizar(Rota rota, String endereco) {
        long agora = agora();
        Janela janela = obterJanela(origens, new Origem(rota, endereco), MAX_ORIGENS, agora);
        int maximo = switch (rota) {
            case VOLUME_POST -> config.postsPorMinuto();
            case CSRF -> config.tokensCsrfPorMinuto();
            case CADASTRO -> config.cadastrosPorMinuto();
            case LOGIN -> config.loginsPorMinuto();
            case SENHA -> config.alteracoesSenhaPorMinuto();
        };
        if (janela.quantidade >= maximo) {
            throw expiraEm(janela, agora);
        }
        janela.quantidade++;
    }

    synchronized Tentativa reservarLogin(String email, String endereco) {
        long agora = agora();
        var chave = new Identificador(email, endereco);
        Janela janela = obterJanela(identificadores, chave, MAX_IDENTIFICADORES, agora);
        int limite = config.falhasLoginPorMinuto();
        if (janela.quantidade >= limite) {
            throw expiraEm(janela, agora);
        }
        if (janela.pendentes >= limite - janela.quantidade) {
            throw new Excedido(1);
        }
        janela.pendentes++;
        return new Tentativa(chave);
    }

    Processamento reservarProcessamento() {
        if (!processamento.tryAcquire()) {
            throw new Excedido(1);
        }
        return processamento::release;
    }

    interface Processamento extends AutoCloseable {
        @Override
        void close();
    }

    private synchronized void concluir(Identificador chave, Resultado resultado) {
        long agora = agora();
        Janela janela = identificadores.get(chave);
        janela.renovarSeExpirada(agora);
        janela.pendentes--;
        switch (resultado) {
            case SUCESSO -> janela.quantidade = 0;
            case FALHA -> janela.quantidade++;
            case INDEFINIDO -> { }
        }
        if (janela.pendentes == 0 && janela.quantidade == 0) {
            identificadores.remove(chave);
        }
    }

    private long agora() {
        long agora = relogioAutenticacao.getAsLong();
        if (agora - ultimaLimpeza >= MINUTO) {
            limpar(origens, agora);
            limpar(identificadores, agora);
            ultimaLimpeza = agora;
        }
        return agora;
    }

    private static <K> Janela obterJanela(Map<K, Janela> janelas, K chave, int capacidade, long agora) {
        Janela janela = janelas.get(chave);
        if (janela == null) {
            if (janelas.size() >= capacidade) {
                limpar(janelas, agora);
                if (janelas.size() >= capacidade) {
                    throw new Excedido(60);
                }
            }
            janela = new Janela(agora);
            janelas.put(chave, janela);
        }
        janela.renovarSeExpirada(agora);
        return janela;
    }

    private static void limpar(Map<?, Janela> janelas, long agora) {
        janelas.values().removeIf(janela -> janela.pendentes == 0 && agora - janela.inicio >= MINUTO);
    }

    private static Excedido expiraEm(Janela janela, long agora) {
        long restante = MINUTO - (agora - janela.inicio);
        return new Excedido(TimeUnit.NANOSECONDS.toSeconds(restante - 1) + 1);
    }

    private enum Resultado { INDEFINIDO, SUCESSO, FALHA }

    final class Tentativa implements AutoCloseable {
        private final Identificador chave;
        private Resultado resultado = Resultado.INDEFINIDO;

        private Tentativa(Identificador chave) {
            this.chave = chave;
        }

        void sucesso() {
            resultado = Resultado.SUCESSO;
        }

        void falha() {
            resultado = Resultado.FALHA;
        }

        @Override
        public void close() {
            concluir(chave, resultado);
        }
    }

    static final class Excedido extends RuntimeException {
        private final long aguardarSegundos;

        Excedido(long aguardarSegundos) {
            this.aguardarSegundos = aguardarSegundos;
        }

        String retryAfter() {
            return Long.toString(aguardarSegundos);
        }
    }

    private record Origem(Rota rota, String endereco) {}
    private record Identificador(String email, String endereco) {}

    private static final class Janela {
        private long inicio;
        private int quantidade;
        private int pendentes;

        private Janela(long inicio) {
            this.inicio = inicio;
        }

        private void renovarSeExpirada(long agora) {
            if (agora - inicio >= MINUTO) {
                inicio = agora;
                quantidade = 0;
            }
        }
    }
}
