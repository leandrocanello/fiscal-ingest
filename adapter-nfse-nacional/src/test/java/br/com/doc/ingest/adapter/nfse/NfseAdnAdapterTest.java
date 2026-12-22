package br.com.doc.ingest.adapter.nfse;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

import br.com.doc.ingest.adapter.fake.BlobStoreEmMemoria;
import br.com.doc.ingest.adapter.nfse.transporte.TransporteRestHttpJdk;
import br.com.doc.ingest.domain.adapter.BuscarLoteResultado;
import br.com.doc.ingest.domain.adapter.ContextoConsulta;
import br.com.doc.ingest.domain.adapter.Credencial;
import br.com.doc.ingest.domain.adapter.Cursor;
import br.com.doc.ingest.domain.adapter.Desfecho;
import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.blob.Sha256;
import br.com.doc.ingest.domain.ledger.StatusNsu;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.Documento;
import br.com.doc.ingest.domain.model.Nsu;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.RecordComponent;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** buscarLote do ADN contra WireMock em localhost (inv. 14). Fixtures sintéticas. */
@DisplayName("NfseAdnAdapter.buscarLote com WireMock")
class NfseAdnAdapterTest {

    private static final String BASE = "/contribuintes/DFe";
    private static final Cnpj CNPJ = new Cnpj("11111111000191");
    private static final Instant AGORA = Instant.parse("2026-12-01T15:00:00Z");
    private static final ContextoConsulta CONTEXTO = new ContextoConsulta(FonteAdn.NFSE_ADN, CNPJ);

    private static final String XML_NFSE_1 = "<NFSe><infNFSe>sintetica 1</infNFSe></NFSe>";
    private static final String XML_NFSE_2 = "<NFSe><infNFSe>sintetica 2</infNFSe></NFSe>";
    private static final String XML_EVT = "<evento><infEvento>sintetico</infEvento></evento>";

    private WireMockServer servidor;
    private BlobStoreEspiao blobs;
    private NfseAdnAdapter adapter;

    @BeforeEach
    void subir() {
        servidor = new WireMockServer(options().dynamicPort());
        servidor.start();
        blobs = new BlobStoreEspiao(new BlobStoreEmMemoria());
        adapter = adapterCom(blobs, Ambiente.PRODUCAO);
    }

    @AfterEach
    void parar() {
        servidor.stop();
    }

    private NfseAdnAdapter adapterCom(BlobStore store, Ambiente ambiente) {
        NfseAdnAdapter novo = new NfseAdnAdapter(FonteAdn.NFSE_ADN, ambiente,
                URI.create("http://localhost:" + servidor.port() + BASE), store,
                Clock.fixed(AGORA, ZoneOffset.UTC),
                credencial -> new TransporteRestHttpJdk(HttpClient.newHttpClient(), Duration.ofSeconds(5), 1024 * 1024),
                1024 * 1024);
        novo.autenticar(new Credencial(new byte[] {1}, new char[0]));
        return novo;
    }

    private static String caminho(long nsu) {
        return BASE + "/" + nsu + "?cnpjConsulta=" + CNPJ.valor() + "&lote=true";
    }

    private void responder(long nsu, int status, String corpo) {
        servidor.stubFor(get(urlEqualTo(caminho(nsu))).willReturn(aResponse().withStatus(status)
                .withHeader("Content-Type", "application/json").withBody(corpo)));
    }

    static String gzipBase64(String xml) {
        var saida = new ByteArrayOutputStream();
        try (var gz = new GZIPOutputStream(saida)) {
            gz.write(xml.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return Base64.getEncoder().encodeToString(saida.toByteArray());
    }

    static String item(long nsu, String tipo, String xml) {
        return "{\"NSU\":" + nsu + ",\"ChaveAcesso\":\"00000000000000000000000000000000000000000000000001\","
                + "\"TipoDocumento\":\"" + tipo + "\",\"ArquivoXml\":\"" + gzipBase64(xml) + "\"}";
    }

    static String lote(String... itens) {
        return "{\"StatusProcessamento\":\"DOCUMENTOS_LOCALIZADOS\",\"Erros\":[],\"LoteDFe\":["
                + String.join(",", itens) + "]}";
    }

    private String loteDeTres() {
        return lote(item(101, "NFSE", XML_NFSE_1), item(102, "NFSE", XML_NFSE_2), item(103, "EVENTO", XML_EVT));
    }

    @Test
    @DisplayName("consulta GET {base}/{nsu do cursor}?cnpjConsulta={cnpj}&lote=true")
    void consultaANsuDoCursor() {
        responder(100, 200, loteDeTres());

        adapter.buscarLote(CONTEXTO, new Cursor("100"));

        servidor.verify(getRequestedFor(urlEqualTo(caminho(100))));
    }

    @Test
    @DisplayName("cursor inicial consulta o NSU 0")
    void cursorInicialEhNsuZero() {
        responder(0, 200, loteDeTres());

        adapter.buscarLote(CONTEXTO, Cursor.inicial());

        servidor.verify(getRequestedFor(urlEqualTo(caminho(0))));
    }

    @Test
    @DisplayName("envelope JSON gravado antes de interpretar, com chave .envelope.json, e devolvido no resultado")
    void envelopeGravadoAntesDeInterpretar() {
        String corpo = loteDeTres();
        responder(100, 200, corpo);

        BuscarLoteResultado r = adapter.buscarLote(CONTEXTO, new Cursor("100"));

        String sha = Sha256.hex(corpo.getBytes(StandardCharsets.UTF_8));
        String chaveEnvelope = "raw/pull/NFSE_ADN/PRODUCAO/11111111000191/2026/12/01/" + sha + ".envelope.json";
        assertThat(blobs.chavesGravadas.get(0)).isEqualTo(chaveEnvelope);
        assertThat(r.envelope()).contains(new BlobRef(chaveEnvelope, sha));
        assertThat(blobs.ler(r.envelope().orElseThrow())).hasValueSatisfying(
                bytes -> assertThat(new String(bytes, StandardCharsets.UTF_8)).isEqualTo(corpo));
    }

    @Test
    @DisplayName("homologação entra na chave do envelope e dos documentos")
    void ambienteNaChave() {
        responder(100, 200, loteDeTres());
        BlobStoreEspiao outro = new BlobStoreEspiao(new BlobStoreEmMemoria());

        adapterCom(outro, Ambiente.HOMOLOGACAO).buscarLote(CONTEXTO, new Cursor("100"));

        assertThat(outro.chavesGravadas).isNotEmpty()
                .allSatisfy(c -> assertThat(c).startsWith("raw/pull/NFSE_ADN/HOMOLOGACAO/11111111000191/"));
    }

    @Test
    @DisplayName("cada item vira um blob raw/pull/NFSE_ADN/{amb}/{cnpj}/nsu/{nsu 15}-{sha}.xml com o XML descompactado")
    void cadaItemViraBlobDescompactado() {
        responder(100, 200, loteDeTres());

        BuscarLoteResultado r = adapter.buscarLote(CONTEXTO, new Cursor("100"));

        assertThat(r.documentos()).hasSize(3);
        List<String> xmls = List.of(XML_NFSE_1, XML_NFSE_2, XML_EVT);
        for (int i = 0; i < 3; i++) {
            Documento d = r.documentos().get(i);
            byte[] esperado = xmls.get(i).getBytes(StandardCharsets.UTF_8);
            String sha = Sha256.hex(esperado);
            BlobRef ref = d.blobRef().orElseThrow();
            assertThat(ref).isEqualTo(new BlobRef(String.format(
                    "raw/pull/NFSE_ADN/PRODUCAO/11111111000191/nsu/%015d-%s.xml", 101 + i, sha), sha));
            assertThat(blobs.ler(ref)).hasValueSatisfying(b -> assertThat(b).isEqualTo(esperado));
        }
    }

    @Test
    @DisplayName("Documento: fonte NFSE_ADN, modelo NFSE, TipoDocumento bruto, status por tipo, sem chave, id determinístico")
    void metadadosDoDocumento() {
        responder(100, 200, loteDeTres());

        List<Documento> docs = adapter.buscarLote(CONTEXTO, new Cursor("100")).documentos();

        assertThat(docs).extracting(Documento::nsu).containsExactly(new Nsu(101), new Nsu(102), new Nsu(103));
        assertThat(docs).allSatisfy(d -> {
            assertThat(d.fonte()).isEqualTo(FonteAdn.NFSE_ADN);
            assertThat(d.cnpjDestinatario()).isEqualTo(CNPJ);
            assertThat(d.modelo()).isEqualTo("NFSE");
            assertThat(d.recebidoEm()).isEqualTo(AGORA);
            assertThat(d.chave()).isEmpty();
            assertThat(d.id()).isEqualTo(UUID.nameUUIDFromBytes(
                    ("NFSE_ADN|PRODUCAO|11111111000191|" + d.nsu().valor()).getBytes(StandardCharsets.UTF_8)));
        });
        assertThat(docs).extracting(Documento::tipoConteudo).containsExactly("NFSE", "NFSE", "EVENTO");
        assertThat(docs).extracting(Documento::schema).containsExactly("NFSE", "NFSE", "EVENTO");
        assertThat(docs).extracting(Documento::statusNsu)
                .containsExactly(StatusNsu.BAIXADO, StatusNsu.BAIXADO, StatusNsu.EVENTO);
    }

    @Test
    @DisplayName("TipoDocumento desconhecido ou ausente → DESCARTADO, mas o blob é gravado")
    void tipoDesconhecidoEhDescartadoComBlob() {
        responder(100, 200, lote(item(101, "OUTRO_TIPO", XML_NFSE_1),
                "{\"NSU\":102,\"ArquivoXml\":\"" + gzipBase64(XML_NFSE_2) + "\"}"));

        BuscarLoteResultado r = adapter.buscarLote(CONTEXTO, new Cursor("100"));

        assertThat(r.desfecho()).isInstanceOf(Desfecho.Ok.class);
        assertThat(r.documentos()).extracting(Documento::statusNsu)
                .containsExactly(StatusNsu.DESCARTADO, StatusNsu.DESCARTADO);
        assertThat(r.documentos()).extracting(Documento::tipoConteudo).containsExactly("OUTRO_TIPO", "");
        assertThat(r.documentos()).allSatisfy(d -> assertThat(blobs.ler(d.blobRef().orElseThrow())).isPresent());
    }

    @Test
    @DisplayName("proximoCursor/ultNsu = maior NSU devolvido; temMais = true quando houve documento novo (DA-124)")
    void cursorAvancaParaOMaiorNsuETemMais() {
        responder(100, 200, lote(item(103, "NFSE", XML_NFSE_1), item(101, "NFSE", XML_NFSE_2)));

        BuscarLoteResultado r = adapter.buscarLote(CONTEXTO, new Cursor("100"));

        assertThat(r.desfecho()).isInstanceOf(Desfecho.Ok.class);
        assertThat(r.ultNsu()).isEqualTo(new Nsu(103));
        assertThat(r.proximoCursor()).isEqualTo(new Cursor("103"));
        assertThat(r.temMais()).isTrue();
    }

    @Test
    @DisplayName("inv. 3: Documento não tem chave de acesso nem bytes/XML, só BlobRef")
    void documentoNaoTemChaveNemBytes() {
        responder(100, 200, loteDeTres());

        List<Documento> docs = adapter.buscarLote(CONTEXTO, new Cursor("100")).documentos();

        assertThat(Arrays.stream(Documento.class.getRecordComponents()).map(RecordComponent::getType))
                .doesNotContain(byte[].class);
        assertThat(docs).isNotEmpty().allSatisfy(d -> {
            assertThat(d.chave()).isEmpty();
            assertThat(d.blobRef()).isPresent();
            assertThat(d.toString()).doesNotContain("sintetica").doesNotContain("<NFSe>");
        });
    }

    /** BlobStore espião: registra a ordem das chaves gravadas e delega. */
    static final class BlobStoreEspiao implements BlobStore {
        private final BlobStore alvo;
        final List<String> chavesGravadas = new ArrayList<>();

        BlobStoreEspiao(BlobStore alvo) {
            this.alvo = alvo;
        }

        @Override
        public BlobRef gravar(String chave, byte[] conteudo, String sha256) {
            chavesGravadas.add(chave);
            return alvo.gravar(chave, conteudo, sha256);
        }

        @Override
        public Optional<byte[]> ler(BlobRef ref) {
            return alvo.ler(ref);
        }
    }
}
