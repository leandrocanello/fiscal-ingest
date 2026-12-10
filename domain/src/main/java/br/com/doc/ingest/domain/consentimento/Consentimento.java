package br.com.doc.ingest.domain.consentimento;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Concessão de consentimento por finalidade (CLAUDE.md §8 e §14).
 *
 * @param validoAte    fim da validade (exclusivo); {@code null} = vale para sempre
 * @param evidenciaRef referência à evidência (contrato), nunca o conteúdo
 */
public record Consentimento(
        long id,
        long tenantId,
        long empresaId,
        Finalidade finalidade,
        String escopo,
        String concedidoPor,
        Instant concedidoEm,
        Instant validoAte,
        String evidenciaRef) {

    public Consentimento {
        Objects.requireNonNull(finalidade, "finalidade");
        Objects.requireNonNull(escopo, "escopo");
        Objects.requireNonNull(concedidoPor, "concedidoPor");
        Objects.requireNonNull(concedidoEm, "concedidoEm");
        Objects.requireNonNull(evidenciaRef, "evidenciaRef");
        if (evidenciaRef.isBlank()) {
            throw new IllegalArgumentException("evidenciaRef vazia");
        }
    }

    /**
     * Vigente em {@code agora} (DA-50): {@code concedidoEm <= agora}, {@code validoAte} nulo ou
     * {@code > agora}, e sem revogação com {@code revogadoEm <= agora}.
     */
    public boolean vigenteEm(Instant agora, Optional<Revogacao> revogacao) {
        Objects.requireNonNull(agora, "agora");
        Objects.requireNonNull(revogacao, "revogacao");
        revogacao.ifPresent(r -> {
            if (r.revogaId() != id) {
                throw new IllegalArgumentException("revogação de outra concessão");
            }
            if (r.revogadoEm().isBefore(concedidoEm)) {
                throw new IllegalArgumentException("revogação anterior à concessão");
            }
        });
        if (agora.isBefore(concedidoEm)) {
            return false;
        }
        if (validoAte != null && !agora.isBefore(validoAte)) {
            return false;
        }
        return revogacao.map(r -> r.revogadoEm().isAfter(agora)).orElse(true);
    }

    /** Vigente e da finalidade pedida. */
    public boolean vigenteEm(Instant agora, Finalidade pedida, Optional<Revogacao> revogacao) {
        return finalidade == pedida && vigenteEm(agora, revogacao);
    }
}
