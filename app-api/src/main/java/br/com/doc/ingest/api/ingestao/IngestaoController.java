package br.com.doc.ingest.api.ingestao;

import br.com.doc.ingest.domain.push.OrigemAutenticada;
import br.com.doc.ingest.domain.push.PedidoRecebimento;
import br.com.doc.ingest.domain.push.RecebimentoRegistrado;
import br.com.doc.ingest.domain.usecase.ReceberArquivoUseCase;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/**
 * {@code POST /v1/ingestao/arquivos} (§6.4 passos 1–3; DA-75): corpo cru, metadados em cabeçalhos
 * percent-encoded (RFC 3986). 202 no primeiro envio, 200 com o mesmo corpo no reenvio. Só fala com o caso de
 * uso; a autenticação é do {@link AutenticacaoIngestaoFilter}.
 */
@RestController
public class IngestaoController {

    static final String CAMINHO = "/v1/ingestao/arquivos";

    private final ReceberArquivoUseCase receber;
    private final long limiteBytes;

    public IngestaoController(ReceberArquivoUseCase receber, PropriedadesIngestao propriedades) {
        this.receber = receber;
        this.limiteBytes = propriedades.limiteBytes();
    }

    @PostMapping(path = CAMINHO,
            consumes = {"application/octet-stream", "application/xml", "application/zip"},
            produces = "application/json")
    public ResponseEntity<RespostaRecebimento> receber(
            @RequestAttribute(AutenticacaoIngestaoFilter.ATRIBUTO_ORIGEM) OrigemAutenticada origem,
            @RequestHeader(name = "X-Nome-Original", required = false) String nomeOriginal,
            @RequestHeader(name = "X-Caminho-Origem", required = false) String caminhoOrigem,
            @RequestHeader(name = "X-Conteudo-Sha256", required = false) String sha256Declarado,
            HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong() > limiteBytes) {
            throw new CorpoAcimaDoLimiteException();
        }
        byte[] corpo = lerComTeto(request.getInputStream());
        if (corpo.length == 0) {
            throw new CorpoVazioException();
        }
        PedidoRecebimento pedido = new PedidoRecebimento(origem, decodificar(nomeOriginal),
                decodificar(caminhoOrigem), sha256Declarado);
        RecebimentoRegistrado r = receber.receber(pedido, corpo);
        return ResponseEntity.status(r.novo() ? HttpStatus.ACCEPTED : HttpStatus.OK)
                .location(URI.create(CAMINHO + "/" + r.id()))
                .body(new RespostaRecebimento(r.id(), r.blob().sha256(), "RECEBIDO"));
    }

    /** Lê no máximo {@code limite + 1} bytes: nunca carrega em memória um corpo maior que o limite. */
    private byte[] lerComTeto(InputStream entrada) throws IOException {
        byte[] corpo = entrada.readNBytes((int) (limiteBytes + 1));
        if (corpo.length > limiteBytes) {
            throw new CorpoAcimaDoLimiteException();
        }
        return corpo;
    }

    /** Percent-decoding da RFC 3986: "+" é literal, diferente do form-urlencoded. */
    static String decodificar(String valor) {
        if (valor == null || valor.isEmpty()) {
            return null;
        }
        return URLDecoder.decode(valor.replace("+", "%2B"), StandardCharsets.UTF_8);
    }
}
