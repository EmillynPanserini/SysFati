package br.com.sysfati.api;

import org.springframework.data.domain.PageRequest;

final class Paginacao {

    private Paginacao() {}

    static PageRequest de(int pagina, int tamanho) {
        if (pagina < 0 || tamanho < 1 || tamanho > 100 || (long) pagina * tamanho > Integer.MAX_VALUE) {
            throw new EntradaInvalida();
        }
        return PageRequest.of(pagina, tamanho);
    }

    static final class EntradaInvalida extends IllegalArgumentException {}
}
