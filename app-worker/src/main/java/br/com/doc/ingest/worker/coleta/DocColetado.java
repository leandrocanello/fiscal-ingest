package br.com.doc.ingest.worker.coleta;

import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.model.Nsu;

import java.time.Instant;
import java.util.Objects;

/** Conteúdo da mensagem {@code docs.coletados} (sem o id do ledger, resolvido pelo consumidor). Sem XML (inv. 3). */
public record DocColetado(FonteId fonte, Cnpj cnpjConsultado, Ambiente ambiente, Nsu nsu,
                          BlobRef blob, String schema, Instant recebidoEm) {

    public DocColetado {
        Objects.requireNonNull(fonte, "fonte");
        Objects.requireNonNull(cnpjConsultado, "cnpjConsultado");
        Objects.requireNonNull(ambiente, "ambiente");
        Objects.requireNonNull(nsu, "nsu");
        Objects.requireNonNull(blob, "blob");
        Objects.requireNonNull(schema, "schema");
        Objects.requireNonNull(recebidoEm, "recebidoEm");
    }
}
