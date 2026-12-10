package br.com.sysfati.domain.contabil.enums;

public enum ClassificacaoDFC {
    CAIXA, OPERACIONAL, INVESTIMENTO, FINANCIAMENTO;

    public static ClassificacaoDFC padrao(String codigo, GrupoConta grupo, ClassificacaoBP bp) {
        if (codigo.equals("1.1.01.001") || codigo.equals("1.1.01.002")) return CAIXA;
        if (grupo == GrupoConta.PATRIMONIO_LIQUIDO || codigo.startsWith("2.1.04.") || codigo.startsWith("2.2.01.") || codigo.equals("2.1.05.003")) return FINANCIAMENTO;
        if (grupo == GrupoConta.ATIVO && (bp == ClassificacaoBP.ATIVO_NAO_CIRCULANTE || codigo.equals("1.1.01.003"))) return INVESTIMENTO;
        return OPERACIONAL;
    }
}
