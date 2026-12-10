package br.com.sysfati.domain.contabil;

public final class ErroContabil {

    private ErroContabil() {}

    public static final class ParametrosInvalidos extends IllegalArgumentException {
        public ParametrosInvalidos(String mensagem) {
            super(mensagem);
        }
    }

    public static final class RecursoIndisponivel extends IllegalArgumentException {
        public RecursoIndisponivel(String mensagem) {
            super(mensagem);
        }
    }

    public static final class RegraViolada extends IllegalArgumentException {
        public RegraViolada(String mensagem, Throwable causa) {
            super(mensagem, causa);
        }

        public RegraViolada(String mensagem) {
            super(mensagem);
        }
    }

    public static final class Invariante extends IllegalStateException {
        public Invariante(String mensagem) {
            super(mensagem);
        }
    }

    public static final class Conflito extends IllegalStateException {
        public Conflito(String mensagem) {
            super(mensagem);
        }
    }
}
