package br.com.doc.ingest.domain.push;

import java.util.Objects;

/**
 * Quem enviou um arquivo pela porta push, já autenticado (DA-70). Só ids: nunca o token.
 *
 * @param agenteId obrigatório no canal {@code AGENTE} e proibido nos demais (mesma regra do {@link NovoRecebimento})
 */
public record OrigemAutenticada(long tenantId, CanalRecebimento canal, Long agenteId) {

    public OrigemAutenticada {
        if (tenantId <= 0) {
            throw new IllegalArgumentException("tenantId deve ser positivo");
        }
        Objects.requireNonNull(canal, "canal");
        if ((canal == CanalRecebimento.AGENTE) != (agenteId != null)) {
            throw new IllegalArgumentException("agenteId é obrigatório no canal AGENTE e proibido nos demais");
        }
    }

    public static OrigemAutenticada agente(long tenantId, long agenteId) {
        return new OrigemAutenticada(tenantId, CanalRecebimento.AGENTE, agenteId);
    }
}
