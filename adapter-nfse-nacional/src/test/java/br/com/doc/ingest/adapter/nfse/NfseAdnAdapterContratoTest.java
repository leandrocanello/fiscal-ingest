package br.com.doc.ingest.adapter.nfse;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

import br.com.doc.ingest.adapter.contrato.SourceAdapterContrato;
import br.com.doc.ingest.adapter.fake.BlobStoreEmMemoria;
import br.com.doc.ingest.adapter.nfse.transporte.TransporteRestHttpJdk;
import br.com.doc.ingest.domain.adapter.ContextoConsulta;
import br.com.doc.ingest.domain.adapter.Credencial;
import br.com.doc.ingest.domain.adapter.SourceAdapter;
import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

/** Roda a suíte de contrato do SourceAdapter contra o NfseAdnAdapter com WireMock em localhost (inv. 14). */
class NfseAdnAdapterContratoTest extends SourceAdapterContrato {

    private static final String BASE = "/contribuintes/DFe";
    private static final String E2220 = "{\"StatusProcessamento\":\"NENHUM_DOCUMENTO_LOCALIZADO\",\"LoteDFe\":[],"
            + "\"Erros\":[{\"Codigo\":\"E2220\",\"Descricao\":\"sintetico\"}]}";

    /** CNPJ consultado; a subclasse alfanumérica troca só isto. */
    protected Cnpj cnpj() {
        return new Cnpj("11111111000191");
    }

    private WireMockServer servidor;
    private BlobStoreEmMemoria blobs;
    private NfseAdnAdapter adapter;

    @BeforeEach
    void montar() {
        servidor = new WireMockServer(options().dynamicPort());
        servidor.start();
        blobs = new BlobStoreEmMemoria();
        adapter = new NfseAdnAdapter(FonteAdn.NFSE_ADN, Ambiente.PRODUCAO,
                URI.create("http://localhost:" + servidor.port() + BASE), blobs,
                Clock.fixed(Instant.parse("2026-12-01T15:00:00Z"), ZoneOffset.UTC),
                credencial -> new TransporteRestHttpJdk(HttpClient.newHttpClient(), Duration.ofSeconds(5),
                        1024 * 1024),
                1024 * 1024);
        adapter.autenticar(new Credencial(new byte[] {1}, new char[0]));
    }

    @AfterEach
    void parar() {
        servidor.stop();
    }

    @Override
    protected SourceAdapter adapter() {
        return adapter;
    }

    @Override
    protected ContextoConsulta contexto() {
        return new ContextoConsulta(FonteAdn.NFSE_ADN, cnpj());
    }

    @Override
    protected BlobStore blobs() {
        return blobs;
    }

    /** A partir do NSU 0 vem o lote 1..n; depois do n (ou qualquer outro NSU), 404 com E2220. */
    @Override
    protected void prepararLote(int n) {
        List<String> itens = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            itens.add(NfseAdnAdapterTest.item(i, "NFSE", "<NFSe><infNFSe>sintetica " + i + "</infNFSe></NFSe>"));
        }
        servidor.stubFor(get(urlPathMatching(BASE + "/.*")).atPriority(2).willReturn(json(404, E2220)));
        servidor.stubFor(get(urlEqualTo(caminho(0))).atPriority(1)
                .willReturn(json(200, NfseAdnAdapterTest.lote(itens.toArray(String[]::new)))));
    }

    @Override
    protected void prepararVazio() {
        servidor.stubFor(get(urlPathMatching(BASE + "/.*")).willReturn(json(404, E2220)));
    }

    @Override
    protected void prepararFalhaTemporaria() {
        servidor.stubFor(get(urlPathMatching(BASE + "/.*")).willReturn(aResponse().withStatus(503)));
    }

    private String caminho(long nsu) {
        return BASE + "/" + nsu + "?cnpjConsulta=" + cnpj().valor() + "&lote=true";
    }

    private static ResponseDefinitionBuilder json(int status, String corpo) {
        return aResponse().withStatus(status).withHeader("Content-Type", "application/json").withBody(corpo);
    }
}
