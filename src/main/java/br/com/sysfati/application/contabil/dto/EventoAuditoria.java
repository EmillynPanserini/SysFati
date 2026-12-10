package br.com.sysfati.application.contabil.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record EventoAuditoria(UUID id, OffsetDateTime ocorridoEm, String acao, UUID usuarioId,
                             UUID empresaId, String entidade, UUID entidadeId,
                             Detalhes anteriores, Detalhes novos) {

    public record Detalhes(Map<String, String> campos, List<Map<String, String>> competencias,
                           @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Map<String, String>> partidas) {
        public Detalhes {
            campos = Map.copyOf(campos);
            competencias = competencias.stream().map(Map::copyOf).toList();
            partidas = partidas.stream().map(Map::copyOf).toList();
        }
    }

    public record Filtro(OffsetDateTime inicio, OffsetDateTime fim, String acao, String entidade, UUID entidadeId) {}

    public record Pagina(int pagina, int tamanho, boolean temProxima, List<EventoAuditoria> eventos) {
        public Pagina {
            eventos = List.copyOf(eventos);
        }
    }
}
