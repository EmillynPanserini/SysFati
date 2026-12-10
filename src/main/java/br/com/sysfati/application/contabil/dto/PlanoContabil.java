package br.com.sysfati.application.contabil.dto;

import br.com.sysfati.domain.contabil.enums.ClassificacaoBP;
import br.com.sysfati.domain.contabil.enums.ClassificacaoDRE;
import br.com.sysfati.domain.contabil.enums.GrupoConta;
import br.com.sysfati.domain.contabil.enums.NaturezaConta;
import br.com.sysfati.domain.contabil.enums.TipoConta;

import java.util.List;
import java.util.UUID;

public record PlanoContabil(UUID id, UUID empresaId, int modeloVersao, List<Conta> contas) {

    public PlanoContabil {
        contas = List.copyOf(contas);
    }

    public record Conta(UUID id, String codigo, String descricao, TipoConta tipo, NaturezaConta natureza,
                        GrupoConta grupo, ClassificacaoBP classificacaoBP, ClassificacaoDRE classificacaoDRE,
                        UUID contaPaiId, boolean redutora, UUID contaReduzidaId, boolean ativa,
                        UUID modeloContaId, br.com.sysfati.domain.contabil.enums.ClassificacaoDFC classificacaoDFC) {}
}
