package br.com.doc.ingest.api.agente;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Corpo do {@code POST /v1/agente/ativacao} (DA-112). O código chega em {@code char[]} para poder ser zerado;
 * o {@code toString} não o mostra (inv. 13). Campos desconhecidos são ignorados (compatibilidade com agentes
 * mais novos).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record PedidoAtivacao(char[] codigo, String nome, String so, String versao) {

    @Override
    public String toString() {
        return "PedidoAtivacao[codigo=***, nome=" + nome + ", so=" + so + ", versao=" + versao + "]";
    }
}
