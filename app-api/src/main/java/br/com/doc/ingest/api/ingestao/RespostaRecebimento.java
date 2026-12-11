package br.com.doc.ingest.api.ingestao;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/** Corpo de 202 e 200 do {@code POST /v1/ingestao/arquivos}: idêntico no reenvio (§6.4). */
@JsonPropertyOrder({"recebimento_id", "sha256", "status"})
public record RespostaRecebimento(@JsonProperty("recebimento_id") long recebimentoId,
                                  @JsonProperty("sha256") String sha256,
                                  @JsonProperty("status") String status) {
}
