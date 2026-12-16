package br.com.doc.ingest.api.agente;

import br.com.doc.ingest.domain.push.FalhaAtivacaoException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Erros da API do agente em problem+json (RFC 9457; DA-112), restritos ao pacote {@code api.agente}. Corpos
 * fixos: nunca ecoam código, token, corpo ou a mensagem original (inv. 13). O 401 da ativação não leva
 * {@code WWW-Authenticate}: a rota não usa Bearer.
 */
@RestControllerAdvice(basePackageClasses = ErrosAgenteAdvice.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ErrosAgenteAdvice {

    static final String RETRY_AFTER_SEGUNDOS = "30";
    private static final Logger LOG = LoggerFactory.getLogger(ErrosAgenteAdvice.class);

    @ExceptionHandler(PedidoAtivacaoInvalidoException.class)
    ResponseEntity<ProblemDetail> pedidoInvalido() {
        return problema(HttpStatus.BAD_REQUEST, "Pedido de ativação inválido.");
    }

    @ExceptionHandler(CodigoAtivacaoRecusadoException.class)
    ResponseEntity<ProblemDetail> codigoRecusado() {
        return problema(HttpStatus.UNAUTHORIZED, "Código de ativação inválido, expirado ou já usado.");
    }

    @ExceptionHandler(FalhaAtivacaoException.class)
    ResponseEntity<ProblemDetail> falhaAtivacao(FalhaAtivacaoException e) {
        LOG.warn("agente: falha no ciclo de vida codigo={}; respondendo 503", e.codigo());
        ResponseEntity<ProblemDetail> r = problema(HttpStatus.SERVICE_UNAVAILABLE,
                "Serviço temporariamente indisponível; tente de novo com o mesmo código.");
        return ResponseEntity.status(r.getStatusCode())
                .header(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SEGUNDOS)
                .body(r.getBody());
    }

    private static ResponseEntity<ProblemDetail> problema(HttpStatus status, String detalhe) {
        return ResponseEntity.status(status).body(ProblemDetail.forStatusAndDetail(status, detalhe));
    }
}
