package br.com.sysfati.api;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.Locale;
import java.util.StringJoiner;

/**
 * Nome padronizado dos arquivos exportados (PDF e Excel): {@code sysfati-<documento>-<empresa>-<recorte>.<ext>}.
 * Sem identificadores internos; só letras minúsculas sem acento, dígitos e hífens (o frontend recusa outros
 * caracteres). Datas em ISO para ordenar corretamente no explorador de arquivos.
 */
final class NomesArquivo {

    private static final int LIMITE_TRECHO = 40;

    private NomesArquivo() {
    }

    static String intervalo(String documento, String empresa, LocalDate inicio, LocalDate fim, String extensao) {
        String recorte = inicio == null || fim == null ? null
                : inicio.equals(fim) ? inicio.toString() : inicio + "-a-" + fim;
        return montar(extensao, documento, empresa, recorte);
    }

    static String naData(String documento, String empresa, LocalDate data, String extensao) {
        return montar(extensao, documento, empresa, data == null ? null : data.toString());
    }

    static String semRecorte(String documento, String empresa, String extensao) {
        return montar(extensao, documento, empresa, null);
    }

    static String trecho(String texto) {
        if (texto == null) {
            return "";
        }
        String simples = Normalizer.normalize(texto, Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (simples.length() > LIMITE_TRECHO) {
            simples = simples.substring(0, LIMITE_TRECHO).replaceAll("-+$", "");
        }
        return simples;
    }

    private static String montar(String extensao, String... partes) {
        var nome = new StringJoiner("-");
        nome.add("sysfati");
        for (String parte : partes) {
            String limpo = parte == null ? "" : parte.matches("[a-z0-9-]+") ? parte : trecho(parte);
            if (!limpo.isEmpty()) {
                nome.add(limpo);
            }
        }
        return nome + "." + extensao;
    }
}
