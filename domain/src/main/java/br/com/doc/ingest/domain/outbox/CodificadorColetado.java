package br.com.doc.ingest.domain.outbox;

import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.model.Documento;

/**
 * Porta: converte um documento coletado (metadado + {@code BlobRef}) na mensagem {@code docs.coletados}
 * do outbox (§8.2). A implementação (JSON) fica fora do domínio.
 */
public interface CodificadorColetado {

    MensagemOutbox codificar(ChaveColeta chave, Documento documento);
}
