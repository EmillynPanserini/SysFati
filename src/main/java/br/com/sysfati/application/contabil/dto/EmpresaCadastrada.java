package br.com.sysfati.application.contabil.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

public record EmpresaCadastrada(UUID id, String razaoSocial, String nomeFantasia, String cnpj,
                               boolean ativa, OffsetDateTime arquivadaEm, UUID arquivadaPor,
                               String motivoArquivamento) {
    public record Alteracoes(Dados dados, boolean alterarRazaoSocial, boolean alterarNomeFantasia,
                            boolean alterarCnpj) {
        public Dados aplicar(EmpresaCadastrada anterior) {
            return new Dados(alterarRazaoSocial ? dados.razaoSocial() : anterior.razaoSocial(),
                    alterarNomeFantasia ? dados.nomeFantasia() : anterior.nomeFantasia(),
                    alterarCnpj ? dados.cnpj() : anterior.cnpj());
        }
    }

    public record Dados(String razaoSocial, String nomeFantasia, String cnpj) {}
}
