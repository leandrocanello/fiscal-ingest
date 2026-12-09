package br.com.doc.ingest.domain.model;

import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.ledger.StatusNsu;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Documento canonico: SOMENTE metadado + BlobRef; NUNCA bytes/XML.
 * Materializa a regra "XML nunca passa pelo core".
 *
 * @param blobRef referência lógica (chave + sha256) ao bruto no blob store, exatamente como
 *                {@code BlobStore.gravar} a devolveu; nunca bytes
 * @param schema atributo bruto de schema da fonte (texto opaco ao core; volta para o parser da mesma fonte)
 * @param statusNsu status do NSU no ledger, decidido pelo adapter
 */
public record Documento(
    UUID id,
    FonteId fonte,
    Cnpj cnpjDestinatario,
    String modelo,
    Nsu nsu,
    Instant recebidoEm,
    String tipoConteudo,
    String schema,
    StatusNsu statusNsu,
    Optional<String> chave,
    Optional<BlobRef> blobRef
) {
    public Documento {
        Objects.requireNonNull(schema, "schema");
        Objects.requireNonNull(statusNsu, "statusNsu");
    }
}
