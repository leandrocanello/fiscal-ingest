package br.com.doc.ingest.api.ingestao;

/** Requisição sem corpo. Vira 400. */
public class CorpoVazioException extends RuntimeException {

    public CorpoVazioException() {
        super("corpo vazio");
    }
}
