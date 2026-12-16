package br.com.doc.ingest.api.agente;

import br.com.doc.ingest.domain.push.OrigemAutenticada;

import java.util.Objects;

/**
 * Agente autenticado pelo Bearer, injetado como argumento do handler pelo {@link AgenteAutenticadoResolver}
 * (DA-112, molde da DA-110). Só ids: nunca o token.
 */
public record AgenteAutenticado(OrigemAutenticada origem) {

    public AgenteAutenticado {
        Objects.requireNonNull(origem, "origem");
    }
}
