package br.com.doc.ingest.api.ingestao;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** O corpo passou do limite configurado; a leitura parou em {@code limite + 1} bytes (DA-73). */
@ResponseStatus(HttpStatus.PAYLOAD_TOO_LARGE)
public class CorpoAcimaDoLimiteException extends RuntimeException {

    public CorpoAcimaDoLimiteException() {
        super("corpo acima do limite");
    }
}
