package br.com.doc.ingest.adapter.nfse;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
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
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.Documento;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.LongRange;
import net.jqwik.api.lifecycle.AfterContainer;
import net.jqwik.api.lifecycle.BeforeContainer;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Propriedades do buscarLote do ADN contra respostas arbitrárias servidas pelo WireMock (inv. 1, 5 e 14).
 * Um servidor só para todas as tentativas, com {@code resetAll} a cada uma. Fixtures sintéticas.
 */
class NfseAdnAdapterPropriedadesTest {

    private static final String BASE = "/contribuintes/DFe";
    private static final Cnpj CNPJ = new Cnpj("11111111000191");
    private static final ContextoConsulta CONTEXTO = new ContextoConsulta(FonteAdn.NFSE_ADN, CNPJ);
    private static final Instant AGORA = Instant.parse("2026-12-01T15:00:00Z");

    private static WireMockServer servidor;

    @BeforeContainer
    static void subir() {
        servidor = new WireMockServer(options().dynamicPort());
        servidor.start();
    }

    @AfterContainer
    static void parar() {
        servidor.stop();
    }

    @BeforeTry
    void limpar() {
        servidor.resetAll();
    }

    /** Resposta arbitrária do ADN: status HTTP + corpo (lote, erros, vazio ou malformado). */
    record Resposta(int status, String corpo) {
        @Override
        public String toString() {
            return "Resposta[" + status + ", " + corpo.length() + " chars]";
        }
    }

    private static String item(long nsu, String tipo, boolean corrompido) {
        String arquivo = corrompido ? "@@nao-e-base64@@" : NfseAdnAdapterTest.gzipBase64("<NFSe>sintetica " + nsu + "</NFSe>");
        return "{\"NSU\":" + nsu + ",\"TipoDocumento\":\"" + tipo + "\",\"ArquivoXml\":\"" + arquivo + "\"}";
    }

    @Provide
    Arbitrary<Resposta> respostas() {
        Arbitrary<Integer> status = Arbitraries.of(200, 200, 200, 400, 401, 403, 404, 408, 429, 500, 503, 302);

        // NSUs repetidos, menores que o cursor e fora de ordem (o cursor vai de 0 a 60)
        Arbitrary<String> itemArb = Combinators.combine(
                Arbitraries.longs().between(0, 80),
                Arbitraries.of("NFSE", "EVENTO", "OUTRO"),
                Arbitraries.integers().between(0, 19).map(i -> i == 0))
                .as(NfseAdnAdapterPropriedadesTest::item);
        Arbitrary<String> lote = itemArb.list().ofMaxSize(6).map(itens ->
                "{\"StatusProcessamento\":\"DOCUMENTOS_LOCALIZADOS\",\"Erros\":[],\"LoteDFe\":["
                        + String.join(",", itens) + "]}");

        Arbitrary<String> codigo = Arbitraries.of("E2210", "E2211", "E2214", "E2220", "E2230", "E2243",
                "E2245", "E2247", "E999", "X123");
        Arbitrary<String> erros = codigo.list().ofMinSize(1).ofMaxSize(3).map(cs -> cs.stream()
                .map(c -> "{\"Codigo\":\"" + c + "\",\"Descricao\":\"descricao do servidor\"}")
                .collect(Collectors.joining(",", "{\"StatusProcessamento\":\"REJEICAO\",\"Erros\":[", "],\"LoteDFe\":[]}")));

        Arbitrary<String> malformado = Arbitraries.of("{", "[]", "nada", "", "{\"LoteDFe\":[{\"NSU\":\"x\"}]}",
                "{\"LoteDFe\":[{\"NSU\":-1,\"ArquivoXml\":\"AA==\"}]}");

        Arbitrary<String> corpo = Arbitraries.frequencyOf(
                net.jqwik.api.Tuple.of(5, lote), net.jqwik.api.Tuple.of(3, erros), net.jqwik.api.Tuple.of(2, malformado));
        return Combinators.combine(status, corpo).as(Resposta::new);
    }

    private BuscarLoteResultado buscar(BlobStore blobs, long entrada, Resposta resposta) {
        servidor.stubFor(get(urlEqualTo(BASE + "/" + entrada + "?cnpjConsulta=" + CNPJ.valor() + "&lote=true"))
                .willReturn(aResponse().withStatus(resposta.status())
                        .withHeader("Content-Type", "application/json").withBody(resposta.corpo())));
        NfseAdnAdapter adapter = new NfseAdnAdapter(FonteAdn.NFSE_ADN, Ambiente.PRODUCAO,
                URI.create("http://localhost:" + servidor.port() + BASE), blobs,
                Clock.fixed(AGORA, ZoneOffset.UTC),
                credencial -> new TransporteRestHttpJdk(HttpClient.newHttpClient(), Duration.ofSeconds(5), 1024 * 1024),
                1024 * 1024);
        adapter.autenticar(new Credencial(new byte[] {1}, new char[0]));
        return adapter.buscarLote(CONTEXTO, new Cursor(Long.toString(entrada)));
    }

    @Property(tries = 150)
    void cursorNuncaRetrocedeNemReentrega(@ForAll @LongRange(min = 0, max = 60) long entrada,
                                          @ForAll("respostas") Resposta resposta) {
        BuscarLoteResultado r = buscar(new BlobStoreEmMemoria(), entrada, resposta);

        assertThat(Long.parseLong(r.proximoCursor().token())).isGreaterThanOrEqualTo(entrada);
        assertThat(r.ultNsu().valor()).isGreaterThanOrEqualTo(entrada);
        List<Long> nsus = r.documentos().stream().map(d -> d.nsu().valor()).toList();
        assertThat(nsus).allSatisfy(n -> assertThat(n).isGreaterThan(entrada));
        assertThat(nsus).doesNotHaveDuplicates();
        if (!nsus.isEmpty()) {
            assertThat(r.ultNsu().valor()).isEqualTo(nsus.stream().mapToLong(Long::longValue).max().orElseThrow());
        }
    }

    @Property(tries = 150)
    void semDocumentoSemAvancoQuandoNaoOk(@ForAll @LongRange(min = 0, max = 60) long entrada,
                                          @ForAll("respostas") Resposta resposta) {
        BuscarLoteResultado r = buscar(new BlobStoreEmMemoria(), entrada, resposta);

        if (!(r.desfecho() instanceof Desfecho.Ok)) {
            assertThat(r.documentos()).isEmpty();
            assertThat(r.proximoCursor()).isEqualTo(new Cursor(Long.toString(entrada)));
            assertThat(r.ultNsu().valor()).isEqualTo(entrada);
            assertThat(r.temMais()).isFalse();
        } else {
            assertThat(r.documentos()).isNotEmpty();
        }
    }

    @Property(tries = 150)
    void envelopeSempreQueHouveCorpo(@ForAll @LongRange(min = 0, max = 60) long entrada,
                                     @ForAll("respostas") Resposta resposta) {
        var memoria = new BlobStoreEmMemoria();
        var gravadas = new ArrayList<String>();
        BlobStore espiao = new BlobStore() {
            @Override
            public BlobRef gravar(String chave, byte[] conteudo, String sha256) {
                gravadas.add(chave);
                return memoria.gravar(chave, conteudo, sha256);
            }

            @Override
            public Optional<byte[]> ler(BlobRef ref) {
                return memoria.ler(ref);
            }
        };
        BuscarLoteResultado r = buscar(espiao, entrada, resposta);

        // todo corpo HTTP vira envelope, gravado antes de qualquer item (inv. 5)
        byte[] corpo = resposta.corpo().getBytes(StandardCharsets.UTF_8);
        assertThat(gravadas).isNotEmpty();
        assertThat(gravadas.get(0)).endsWith(Sha256.hex(corpo) + ".envelope.json");
        assertThat(r.envelope()).isPresent();
        assertThat(memoria.ler(r.envelope().get())).hasValueSatisfying(b -> assertThat(b).isEqualTo(corpo));
        for (Documento d : r.documentos()) {
            assertThat(memoria.ler(d.blobRef().orElseThrow())).isPresent();
        }
    }
}
