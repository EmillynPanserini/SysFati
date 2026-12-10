package br.com.sysfati.application.contabil.dto;

import org.springframework.data.domain.Slice;

import java.util.List;

public record Pagina<T>(int pagina, int tamanho, boolean temProxima, List<T> itens) {

    public static <T> Pagina<T> de(Slice<T> fatia) {
        return new Pagina<>(fatia.getNumber(), fatia.getSize(), fatia.hasNext(), fatia.getContent());
    }
}
