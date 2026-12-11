package br.com.doc.ingest.domain.feed;

import java.time.Instant;
import java.util.Objects;

/**
 * Item do feed como o leitor o vê (§11.2): só identificadores, tipo e instante, sem XML (DA-76).
 *
 * @param seq         posição no feed, atribuída pelo sequenciador único (§11.3)
 * @param empresaId   empresa afetada
 * @param documentoId documento canônico
 * @param tipo        recebido ou atualizado
 * @param ocorridoEm  quando o catálogo registrou a mudança
 */
public record ItemFeed(long seq, long empresaId, long documentoId, TipoMudanca tipo, Instant ocorridoEm) {

    public ItemFeed {
        if (seq <= 0 || empresaId <= 0 || documentoId <= 0) {
            throw new IllegalArgumentException("seq, empresaId e documentoId devem ser positivos");
        }
        Objects.requireNonNull(tipo, "tipo");
        Objects.requireNonNull(ocorridoEm, "ocorridoEm");
    }
}
