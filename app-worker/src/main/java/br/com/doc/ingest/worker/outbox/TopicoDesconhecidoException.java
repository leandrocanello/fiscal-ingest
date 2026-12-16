package br.com.doc.ingest.worker.outbox;

/**
 * Mensagem do outbox sem consumidor no worker. Lançar deixa a mensagem pendente no relay (DA-94); a
 * mensagem traz só o tópico, nunca o payload (inv. 13).
 */
public final class TopicoDesconhecidoException extends IllegalStateException {

    public TopicoDesconhecidoException(String topico) {
        super("tópico do outbox sem consumidor no worker: " + topico);
    }
}
