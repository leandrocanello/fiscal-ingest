package br.com.doc.ingest.api.agente;

import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.push.AgenteAtivado;
import br.com.doc.ingest.domain.push.DadosAgente;
import br.com.doc.ingest.domain.usecase.AtivarAgenteUseCase;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Arrays;
import java.util.Optional;

/**
 * {@code POST /v1/agente/ativacao} (§10.4; DA-112): o agente troca o código de uso único por um token próprio.
 * Sem Bearer: o código é a credencial, e a rota fica fora do filtro de ingestão. Corpo JSON de no máximo
 * {@value #LIMITE_BYTES} bytes, lido com teto (entrada não confiável, inv. 9). Código inválido, expirado ou já
 * usado dá o mesmo 401 (sem oráculo). O código e o token ficam em {@code char[]} zerados depois do uso, e o
 * corpo da resposta é serializado aqui para o token poder ser zerado em seguida (inv. 13).
 */
@RestController
public class AtivacaoController {

    static final String CAMINHO = "/v1/agente/ativacao";
    static final int LIMITE_BYTES = 4096;
    /** O código normalizado tem 16 caracteres; com hífens e espaços, folga generosa. */
    static final int MAX_CODIGO = 64;

    private final AtivarAgenteUseCase ativar;
    private final ObjectReader leitor;
    private final ObjectMapper escritor;

    public AtivacaoController(AtivarAgenteUseCase ativar, ObjectMapper mapper) {
        this.ativar = ativar;
        this.leitor = mapper.readerFor(PedidoAtivacao.class);
        this.escritor = mapper;
    }

    @PostMapping(path = CAMINHO, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<byte[]> ativar(HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong() > LIMITE_BYTES) {
            throw new PedidoAtivacaoInvalidoException();
        }
        byte[] corpo = request.getInputStream().readNBytes(LIMITE_BYTES + 1);
        if (corpo.length > LIMITE_BYTES) {
            throw new PedidoAtivacaoInvalidoException();
        }
        PedidoAtivacao pedido = ler(corpo);
        try {
            DadosAgente dados = dadosDe(pedido);
            if (pedido.codigo() == null || pedido.codigo().length > MAX_CODIGO) {
                throw new PedidoAtivacaoInvalidoException();
            }
            Optional<AgenteAtivado> ativado = ativar.ativar(pedido.codigo(), dados);
            if (ativado.isEmpty()) {
                throw new CodigoAtivacaoRecusadoException();
            }
            return criado(ativado.get());
        } finally {
            if (pedido.codigo() != null) {
                Arrays.fill(pedido.codigo(), '\0');
            }
            Arrays.fill(corpo, (byte) 0);
        }
    }

    private PedidoAtivacao ler(byte[] corpo) {
        try {
            PedidoAtivacao pedido = leitor.readValue(corpo);
            if (pedido == null) {
                throw new PedidoAtivacaoInvalidoException();
            }
            return pedido;
        } catch (IOException e) {
            // A mensagem do Jackson pode trazer trechos do corpo (o código): não propaga (inv. 13).
            Arrays.fill(corpo, (byte) 0);
            throw new PedidoAtivacaoInvalidoException();
        }
    }

    private static DadosAgente dadosDe(PedidoAtivacao pedido) {
        try {
            return new DadosAgente(pedido.nome(), pedido.so(), pedido.versao());
        } catch (IllegalArgumentException e) {
            throw new PedidoAtivacaoInvalidoException();
        }
    }

    private ResponseEntity<byte[]> criado(AgenteAtivado ativado) throws IOException {
        char[] token = ativado.credencial().token();
        try {
            RespostaAtivacao resposta = new RespostaAtivacao(ativado.agenteId(), token,
                    ativado.empresas().stream().map(Cnpj::valor).map(RespostaAtivacao.Empresa::new).toList());
            byte[] json = escritor.writeValueAsBytes(resposta);
            return ResponseEntity.status(HttpStatus.CREATED)
                    .cacheControl(CacheControl.noStore())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json);
        } finally {
            Arrays.fill(token, '\0');
            ativado.credencial().zerar();
        }
    }
}
