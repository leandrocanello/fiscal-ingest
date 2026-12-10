package br.com.doc.ingest.domain.consentimento;

import java.time.Instant;
import java.util.Objects;

/**
 * Linha de revogação de uma concessão (DA-50): append-only, no máximo uma por concessão.
 *
 * @param revogaId   id da concessão revogada
 * @param revogadoPor quem revogou
 * @param revogadoEm  instante da revogação
 */
public record Revogacao(long revogaId, String revogadoPor, Instant revogadoEm) {

    public Revogacao {
        Objects.requireNonNull(revogadoPor, "revogadoPor");
        Objects.requireNonNull(revogadoEm, "revogadoEm");
    }
}
