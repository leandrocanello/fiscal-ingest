package br.com.doc.ingest.api.agente;

import br.com.doc.ingest.domain.push.FalhaAtivacaoException;
import br.com.doc.ingest.domain.push.FalhaAutenticacaoException;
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

import java.net.URI;

/**
 * Erros da API do agente em problem+json (RFC 9457; DA-112), restritos ao pacote {@code api.agente}. Corpos
 * fixos: nunca ecoam código, token, CNPJ, parâmetro, corpo ou a mensagem original (inv. 13). O 401 da
 * ativação não leva {@code WWW-Authenticate} (a rota não usa Bearer); o das rotas com Bearer leva.
 */
@RestControllerAdvice(basePackageClasses = ErrosAgenteAdvice.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ErrosAgenteAdvice {

    static final String RETRY_AFTER_SEGUNDOS = "30";
    private static final URI INSTANCIA_EMPRESAS = URI.create("/v1/agente/empresas");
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

    @ExceptionHandler(AgenteNaoAutenticadoException.class)
    ResponseEntity<ProblemDetail> naoAutenticado() {
        ResponseEntity<ProblemDetail> r = problema(HttpStatus.UNAUTHORIZED, "Credencial ausente ou inválida.");
        return ResponseEntity.status(r.getStatusCode())
                .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .body(r.getBody());
    }

    /** Banco fora ao autenticar: retentável, não é "token inválido" (corrige aqui o achado 2 da E5-S02). */
    @ExceptionHandler(FalhaAutenticacaoException.class)
    ResponseEntity<ProblemDetail> falhaAutenticacao(FalhaAutenticacaoException e) {
        LOG.warn("agente: falha ao autenticar codigo={}; respondendo 503", e.codigo());
        ResponseEntity<ProblemDetail> r = problema(HttpStatus.SERVICE_UNAVAILABLE,
                "Serviço temporariamente indisponível; tente de novo.");
        return ResponseEntity.status(r.getStatusCode())
                .header(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SEGUNDOS)
                .body(r.getBody());
    }

    @ExceptionHandler(ParametroInvalidoException.class)
    ResponseEntity<ProblemDetail> parametroInvalido() {
        return problema(HttpStatus.BAD_REQUEST, "Parâmetro de consulta inválido.");
    }

    @ExceptionHandler(EmpresaNaoEncontradaException.class)
    ResponseEntity<ProblemDetail> empresaNaoEncontrada() {
        ResponseEntity<ProblemDetail> r = problema(HttpStatus.NOT_FOUND, "Empresa não encontrada para este agente.");
        // sem isto o Spring preenche "instance" com o URI, que traz o CNPJ pedido
        r.getBody().setInstance(INSTANCIA_EMPRESAS);
        return r;
    }

    private static ResponseEntity<ProblemDetail> problema(HttpStatus status, String detalhe) {
        return ResponseEntity.status(status).body(ProblemDetail.forStatusAndDetail(status, detalhe));
    }
}
