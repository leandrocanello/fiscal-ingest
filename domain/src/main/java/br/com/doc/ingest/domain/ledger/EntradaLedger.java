package br.com.doc.ingest.domain.ledger;

import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.model.Nsu;

import java.util.Objects;
import java.util.Optional;

/**
 * Registro imutável de uma entrada no NSU Ledger append-only.
 *
 * <p>Cada entrada representa um NSU processado (ou identificado como gap)
 * para um (fonte, cnpj). O {@link GapCalculator} usa o conjunto de entradas
 * para reconstruir a sequência e identificar buracos.
 *
 * @param nsu    o número sequencial único
 * @param status o desfecho do processamento deste NSU
 * @param blob   referência ao bruto gravado (ausente em gaps/descartes sem bytes)
 * @param schema schema bruto do documento, texto opaco para o core
 */
public record EntradaLedger(Nsu nsu, StatusNsu status, Optional<BlobRef> blob, Optional<String> schema) {

    public EntradaLedger {
        Objects.requireNonNull(nsu, "nsu");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(blob, "blob");
        Objects.requireNonNull(schema, "schema");
    }

    public EntradaLedger(Nsu nsu, StatusNsu status) {
        this(nsu, status, Optional.empty(), Optional.empty());
    }
}
