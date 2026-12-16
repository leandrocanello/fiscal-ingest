package br.com.doc.ingest.api.agente;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.util.List;

/** Corpo do 201 da ativação (DA-112), em snake_case. O token só aparece aqui, uma vez (inv. 13). */
@JsonPropertyOrder({"agente_id", "token", "empresas"})
record RespostaAtivacao(@JsonProperty("agente_id") long agenteId,
                        @JsonProperty("token") char[] token,
                        @JsonProperty("empresas") List<Empresa> empresas) {

    record Empresa(@JsonProperty("cnpj") String cnpj) {
    }

    @Override
    public String toString() {
        return "RespostaAtivacao[agenteId=" + agenteId + ", token=***, empresas=" + empresas + "]";
    }
}
