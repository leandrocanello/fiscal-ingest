package br.com.doc.ingest.api.ingestao;

/** O corpo passou do limite configurado; a leitura parou em {@code limite + 1} bytes (DA-73). Vira 413. */
public class CorpoAcimaDoLimiteException extends RuntimeException {

    public CorpoAcimaDoLimiteException() {
        super("corpo acima do limite");
    }
}
