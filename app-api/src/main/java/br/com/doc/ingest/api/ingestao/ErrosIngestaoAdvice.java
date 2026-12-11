package br.com.doc.ingest.api.ingestao;

import br.com.doc.ingest.domain.blob.BlobIndisponivelException;
import br.com.doc.ingest.domain.push.FalhaRecebimentoException;
import br.com.doc.ingest.domain.push.Sha256DivergenteException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Erros da porta push em problem+json (RFC 9457; §11.2). Títulos e detalhes são <b>textos fixos</b>: nunca
 * ecoam corpo, token, cabeçalhos ou a mensagem original da exceção (inv. 13). O 415 e os demais erros do
 * Spring MVC vêm do {@link ResponseEntityExceptionHandler}, que já responde com {@link ProblemDetail}.
 */
@RestControllerAdvice
public class ErrosIngestaoAdvice extends ResponseEntityExceptionHandler {

    static final String RETRY_AFTER_SEGUNDOS = "30";
    private static final Logger LOG = LoggerFactory.getLogger(ErrosIngestaoAdvice.class);

    @ExceptionHandler(CorpoAcimaDoLimiteException.class)
    ResponseEntity<ProblemDetail> acimaDoLimite() {
        return problema(HttpStatus.PAYLOAD_TOO_LARGE, "Corpo acima do limite configurado.");
    }

    @ExceptionHandler(CorpoVazioException.class)
    ResponseEntity<ProblemDetail> corpoVazio() {
        return problema(HttpStatus.BAD_REQUEST, "Corpo vazio.");
    }

    @ExceptionHandler(Sha256DivergenteException.class)
    ResponseEntity<ProblemDetail> sha256Divergente() {
        return problema(HttpStatus.BAD_REQUEST, "X-Conteudo-Sha256 não confere com o corpo recebido.");
    }

    @ExceptionHandler(BlobIndisponivelException.class)
    ResponseEntity<ProblemDetail> blobIndisponivel() {
        LOG.warn("ingestao: blob store indisponível; respondendo 503");
        return indisponivel();
    }

    @ExceptionHandler(FalhaRecebimentoException.class)
    ResponseEntity<ProblemDetail> falhaRecebimento(FalhaRecebimentoException e) {
        LOG.warn("ingestao: falha ao registrar recebimento codigo={}; respondendo 503", e.codigo());
        return indisponivel();
    }

    private static ResponseEntity<ProblemDetail> indisponivel() {
        ResponseEntity<ProblemDetail> r = problema(HttpStatus.SERVICE_UNAVAILABLE,
                "Armazenamento temporariamente indisponível; reenvie o mesmo arquivo depois.");
        return ResponseEntity.status(r.getStatusCode())
                .header(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SEGUNDOS)
                .body(r.getBody());
    }

    private static ResponseEntity<ProblemDetail> problema(HttpStatus status, String detalhe) {
        return ResponseEntity.status(status).body(ProblemDetail.forStatusAndDetail(status, detalhe));
    }
}
