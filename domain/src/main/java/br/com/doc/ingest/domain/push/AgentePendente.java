package br.com.doc.ingest.domain.push;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

/**
 * Agente a criar com status {@code PENDENTE} (DA-113): já vinculado às empresas que poderá enviar (DA-115).
 * Leva só o hash do código, nunca o código. O {@code toString} omite o hash.
 */
public record AgentePendente(long tenantId, String nome, Set<Long> empresaIds, String codigoHash,
                             Instant expiraEm, AtorAgente ator) {

    public static final int MAX_NOME = 100;

    public AgentePendente {
        if (tenantId <= 0) {
            throw new IllegalArgumentException("tenantId deve ser positivo");
        }
        if (nome == null || nome.isBlank()) {
            throw new IllegalArgumentException("nome do agente em branco");
        }
        if (nome.length() > MAX_NOME) {
            throw new IllegalArgumentException("nome do agente acima de " + MAX_NOME + " caracteres");
        }
        if (empresaIds == null || empresaIds.isEmpty()) {
            throw new IllegalArgumentException("o agente precisa de ao menos uma empresa");
        }
        empresaIds = Set.copyOf(empresaIds);
        if (empresaIds.stream().anyMatch(id -> id <= 0)) {
            throw new IllegalArgumentException("id de empresa deve ser positivo");
        }
        if (codigoHash == null || !codigoHash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("codigoHash deve ser SHA-256 hex");
        }
        Objects.requireNonNull(expiraEm, "expiraEm");
        Objects.requireNonNull(ator, "ator");
    }

    @Override
    public String toString() {
        return "AgentePendente[tenantId=" + tenantId + ", nome=" + nome + ", empresaIds=" + empresaIds
                + ", expiraEm=" + expiraEm + ", ator=" + ator + "]";
    }
}
