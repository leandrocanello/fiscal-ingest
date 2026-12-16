package br.com.doc.ingest.worker.coleta;

import br.com.doc.ingest.domain.adapter.SourceAdapter;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.FonteId;

import java.util.Optional;

/**
 * Cria um adapter <b>novo</b> por coleta (DA-91): o adapter guarda o transporte da última
 * {@code autenticar}, então compartilhá-lo entre CNPJs usaria o certificado errado (inv. 2).
 */
public interface FabricaAdapterColeta {

    /** Vazio se a fonte ou o ambiente não estão configurados neste worker. */
    Optional<SourceAdapter> criar(FonteId fonte, Ambiente ambiente);
}
