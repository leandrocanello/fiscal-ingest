package br.com.doc.ingest.adapter.nfse.transporte;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Transporte REST do ADN: devolve status e corpo sem interpretar. Inv. 14: só WireMock em localhost. */
class TransporteRestHttpJdkTest {

    private static final String CAMINHO = "/contribuintes/DFe/0?cnpjConsulta=00000000000191&lote=true";

    private WireMockServer servidor;
    private TransporteRestHttpJdk transporte;

    @BeforeEach
    void subir() {
        servidor = new WireMockServer(options().dynamicPort());
        servidor.start();
        transporte = new TransporteRestHttpJdk(HttpClient.newHttpClient(), Duration.ofSeconds(5), 1024 * 1024);
    }

    @AfterEach
    void parar() {
        servidor.stop();
    }

    private URI url() {
        return URI.create("http://localhost:" + servidor.port() + CAMINHO);
    }

    @Test
    void enviaGetComAcceptJson() {
        servidor.stubFor(get(urlEqualTo(CAMINHO)).willReturn(aResponse().withStatus(200).withBody("{}")));

        transporte.buscar(url());

        servidor.verify(getRequestedFor(urlEqualTo(CAMINHO)).withHeader("Accept", equalTo("application/json")));
    }

    @Test
    void status200404E400VoltamComoRespostaHttpSemInterpretar() {
        String corpo = "{\"Erros\":[{\"Codigo\":\"E2220\",\"Descricao\":\"sintetico\"}]}";
        for (int status : new int[] {200, 404, 400}) {
            servidor.stubFor(get(urlEqualTo(CAMINHO)).willReturn(aResponse().withStatus(status).withBody(corpo)));

            ResultadoHttp r = transporte.buscar(url());

            assertThat(r).isEqualTo(new ResultadoHttp.RespostaHttp(status, corpo.getBytes(StandardCharsets.UTF_8)));
        }
    }

    @Test
    void respostaDevolveCorpoByteAByte() {
        byte[] corpo = {0, 1, 2, (byte) 0xFF, (byte) 0xC3, 10, 13, 127};
        servidor.stubFor(get(urlEqualTo(CAMINHO)).willReturn(aResponse().withStatus(200).withBody(corpo)));

        ResultadoHttp r = transporte.buscar(url());

        assertThat(((ResultadoHttp.RespostaHttp) r).corpo()).isEqualTo(corpo);
    }

    @Test
    void atrasoAlemDoTimeoutViraFalhaTimeout() {
        servidor.stubFor(get(urlEqualTo(CAMINHO)).willReturn(aResponse().withStatus(200).withFixedDelay(1500)));
        var curto = new TransporteRestHttpJdk(HttpClient.newHttpClient(), Duration.ofMillis(200), 1024);

        assertThat(curto.buscar(url())).isEqualTo(new ResultadoHttp.FalhaTransporte(ResultadoHttp.Motivo.TIMEOUT));
    }

    @Test
    void portaFechadaViraFalhaConexao() {
        URI fechada = url();
        servidor.stop();

        assertThat(transporte.buscar(fechada))
                .isEqualTo(new ResultadoHttp.FalhaTransporte(ResultadoHttp.Motivo.CONEXAO));
    }

    @Test
    void respostaAcimaDoLimiteViraFalhaRespostaGrandeDemais() {
        servidor.stubFor(get(urlEqualTo(CAMINHO)).willReturn(aResponse().withStatus(200).withBody(new byte[2048])));
        var pequeno = new TransporteRestHttpJdk(HttpClient.newHttpClient(), Duration.ofSeconds(5), 1024);

        assertThat(pequeno.buscar(url()))
                .isEqualTo(new ResultadoHttp.FalhaTransporte(ResultadoHttp.Motivo.RESPOSTA_GRANDE_DEMAIS));
    }

    @Test
    void exatamenteNoLimiteEhAceita() {
        servidor.stubFor(get(urlEqualTo(CAMINHO)).willReturn(aResponse().withStatus(200).withBody(new byte[1024])));
        var pequeno = new TransporteRestHttpJdk(HttpClient.newHttpClient(), Duration.ofSeconds(5), 1024);

        assertThat(((ResultadoHttp.RespostaHttp) pequeno.buscar(url())).corpo()).hasSize(1024);
    }

    @Test
    void toStringDaRespostaNaoMostraCorpo() {
        var resposta = new ResultadoHttp.RespostaHttp(200, "SEGREDO-XYZ".getBytes(StandardCharsets.UTF_8));

        assertThat(resposta.toString()).doesNotContain("SEGREDO-XYZ").contains("200").contains("11");
    }

    @Test
    void falhaNaoExpoeCorpo() {
        servidor.stubFor(get(urlEqualTo(CAMINHO)).willReturn(aResponse().withStatus(200)
                .withBody("SEGREDO-XYZ".repeat(200))));
        var pequeno = new TransporteRestHttpJdk(HttpClient.newHttpClient(), Duration.ofSeconds(5), 1024);

        assertThat(pequeno.buscar(url()).toString()).doesNotContain("SEGREDO-XYZ");
    }

    @Test
    void respostaTemCopiaDefensivaEIgualdadePorConteudo() {
        byte[] original = {1, 2, 3};
        var a = new ResultadoHttp.RespostaHttp(200, original);
        original[0] = 9;

        assertThat(a.corpo()).containsExactly(1, 2, 3);
        a.corpo()[0] = 9;
        assertThat(a.corpo()).containsExactly(1, 2, 3);
        assertThat(a).isEqualTo(new ResultadoHttp.RespostaHttp(200, new byte[] {1, 2, 3}));
        assertThat(a.hashCode()).isEqualTo(new ResultadoHttp.RespostaHttp(200, new byte[] {1, 2, 3}).hashCode());
    }

    @Test
    void limitePadraoEDezesseisMebibytes() {
        assertThat(TransporteRestHttpJdk.LIMITE_PADRAO_BYTES).isEqualTo(16L * 1024 * 1024);
    }
}
