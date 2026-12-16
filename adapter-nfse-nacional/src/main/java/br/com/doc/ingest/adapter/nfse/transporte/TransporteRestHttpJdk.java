package br.com.doc.ingest.adapter.nfse.transporte;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Objects;

/**
 * {@link TransporteRest} sobre {@code java.net.http}; o {@code HttpClient} (e seu SSLContext) é injetado.
 * Cópia do desenho do transporte da NF-e, com GET (DA-122: cópia, não dependência).
 */
public final class TransporteRestHttpJdk implements TransporteRest {

    /** Teto padrão do corpo da resposta (como o DA-7 da NF-e). */
    public static final long LIMITE_PADRAO_BYTES = 16L * 1024 * 1024;

    private final HttpClient cliente;
    private final Duration timeout;
    private final long limiteBytes;

    public TransporteRestHttpJdk(HttpClient cliente, Duration timeout, long limiteBytes) {
        this.cliente = Objects.requireNonNull(cliente);
        this.timeout = Objects.requireNonNull(timeout);
        this.limiteBytes = limiteBytes;
    }

    @Override
    public ResultadoHttp buscar(URI url) {
        HttpRequest requisicao = HttpRequest.newBuilder(url)
                .timeout(timeout)
                .header("Accept", "application/json")
                .GET()
                .build();
        try {
            HttpResponse<InputStream> resposta = cliente.send(requisicao, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream corpo = resposta.body()) {
                byte[] lido = corpo.readNBytes((int) Math.min(limiteBytes + 1, Integer.MAX_VALUE - 8));
                if (lido.length > limiteBytes) {
                    return new ResultadoHttp.FalhaTransporte(ResultadoHttp.Motivo.RESPOSTA_GRANDE_DEMAIS);
                }
                return new ResultadoHttp.RespostaHttp(resposta.statusCode(), lido);
            }
        } catch (HttpTimeoutException e) {
            return new ResultadoHttp.FalhaTransporte(ResultadoHttp.Motivo.TIMEOUT);
        } catch (IOException e) {
            return new ResultadoHttp.FalhaTransporte(ResultadoHttp.Motivo.CONEXAO);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new ResultadoHttp.FalhaTransporte(ResultadoHttp.Motivo.CONEXAO);
        }
    }
}
