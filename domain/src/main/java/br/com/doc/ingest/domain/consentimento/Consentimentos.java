package br.com.doc.ingest.domain.consentimento;

import java.time.Instant;

/** Porta de consentimentos por finalidade (append-only; ADR-016). A hora de concessão e revogação é do relógio da implementação. */
public interface Consentimentos {

    /**
     * Registra uma concessão.
     *
     * @param validoAte fim da validade (exclusivo) ou {@code null} para sempre
     * @return id da concessão
     */
    long conceder(long tenantId, long empresaId, Finalidade finalidade, String escopo, String concedidoPor,
                  Instant validoAte, String evidenciaRef);

    /**
     * Revoga a concessão agora. Idempotente: já revogada devolve {@code false} sem gravar nada.
     *
     * @return {@code true} se gravou a revogação
     * @throws IllegalArgumentException se a concessão não existe para o tenant
     */
    boolean revogar(long tenantId, long concessaoId, String revogadoPor);

    /** Há concessão da finalidade, vigente agora, para a empresa do tenant? */
    boolean vigente(long tenantId, long empresaId, Finalidade finalidade);
}
