package br.com.doc.ingest.worker.ponta;

import br.com.doc.ingest.adapter.nfe.soap.ContratoDistDfe;
import br.com.doc.ingest.certvault.GeradorCertificadoDeTeste;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.cofre.CofreDeCertificados;
import br.com.doc.ingest.domain.cofre.PedidoGuarda;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.usecase.RotacionarCertificadoUseCase;
import br.com.doc.ingest.infra.blob.SeaweedFsTestBase;
import br.com.doc.ingest.infra.postgres.JdbiEstadoColeta;
import br.com.doc.ingest.infra.postgres.JdbiRepositorioCertificados;
import br.com.doc.ingest.infra.postgres.Migracoes;
import br.com.doc.ingest.infra.postgres.PostgresTestBase;
import br.com.doc.ingest.infra.postgres.UsuarioAppCatalogo;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.jdbi.v3.core.Jdbi;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import software.amazon.awssdk.services.s3.S3Client;

import javax.sql.DataSource;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.zip.GZIPOutputStream;

import static br.com.doc.ingest.worker.ponta.XmlSinteticoDfe.chave;
import static br.com.doc.ingest.worker.ponta.XmlSinteticoDfe.procNFe;
import static br.com.doc.ingest.worker.ponta.XmlSinteticoDfe.resNFe;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

/**
 * Montagem comum dos testes de caos do worker (E4-S07): WireMock HTTPS com mTLS obrigatório (inv. 14),
 * Postgres em schema próprio, SeaweedFS, cadastro sintético de uma empresa com certificado no cofre.
 */
final class AmbienteCaosWorker {

    static final String CAMINHO = "/ws/NFeDistribuicaoDFe/NFeDistribuicaoDFe.asmx";
    static final FonteId FONTE = new FonteId("NFE_AN");
    static final Cnpj EMPRESA = new Cnpj("55555555000191");
    static final Cnpj FORNECEDOR = new Cnpj("66666666000191");
    static final char[] SENHA_PFX = "senha-pfx-sintetica".toCharArray();
    static final String SENHA_SERVIDOR = "senha-servidor-sintetica";
    static final Instant DE = Instant.now().minus(Duration.ofDays(1));
    static final Instant ATE = Instant.now().plus(Duration.ofDays(200));

    final String schema;
    final WireMockServer an;
    final byte[] pfxEmpresa;
    final String bucket;
    final S3Client s3;

    private AmbienteCaosWorker(String schema, WireMockServer an, byte[] pfx, String bucket, S3Client s3) {
        this.schema = schema;
        this.an = an;
        this.pfxEmpresa = pfx;
        this.bucket = bucket;
        this.s3 = s3;
    }

    static AmbienteCaosWorker subir(DynamicPropertyRegistry r, String schema, String idWorker) throws Exception {
        Path pasta = Files.createTempDirectory("worker-caos");
        var gerador = new GeradorCertificadoDeTeste(DE, ATE);
        byte[] pfx = gerador.pfxModerno(gerador.titular(EMPRESA.valor()), SENHA_PFX.clone());

        KeyPair parServidor = novoPar();
        X509Certificate certServidor = localhost(parServidor);
        Path keystoreServidor = pasta.resolve("servidor.p12");
        KeyStore ks = vazio();
        ks.setKeyEntry("servidor", parServidor.getPrivate(), SENHA_SERVIDOR.toCharArray(),
                new Certificate[] {certServidor});
        gravar(ks, keystoreServidor, SENHA_SERVIDOR.toCharArray());
        Path confiancaServidor = pasta.resolve("confianca-servidor.p12");
        gravar(comCertificados(gerador.raiz(), gerador.intermediaria()), confiancaServidor,
                SENHA_SERVIDOR.toCharArray());

        WireMockServer an = new WireMockServer(options()
                .httpDisabled(true)
                .dynamicHttpsPort()
                .keystorePath(keystoreServidor.toString())
                .keystoreType("PKCS12")
                .keystorePassword(SENHA_SERVIDOR)
                .keyManagerPassword(SENHA_SERVIDOR)
                .needClientAuth(true)
                .trustStorePath(confiancaServidor.toString())
                .trustStoreType("PKCS12")
                .trustStorePassword(SENHA_SERVIDOR));
        an.start();

        Path truststoreWorker = pasta.resolve("truststore-worker.p12");
        gravar(comCertificados(gerador.raiz(), certServidor), truststoreWorker, new char[0]);

        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = PostgresTestBase.dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        UsuarioAppCatalogo.jdbi(Jdbi.create(ds), schema);
        String url = ((PGSimpleDataSource) PostgresTestBase.dataSource()).getUrl();
        String urlNoSchema = url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;
        S3Client s3 = SeaweedFsTestBase.novoCliente();
        String bucket = SeaweedFsTestBase.novoBucket(s3);

        r.add("fiscal.postgres.url", () -> urlNoSchema);
        r.add("fiscal.postgres.usuario", () -> "catalogo_jdbi_teste");
        r.add("fiscal.postgres.senha", () -> "catalogo_jdbi_teste");
        r.add("fiscal.s3.endpoint", () -> SeaweedFsTestBase.endpoint().toString());
        r.add("fiscal.s3.regiao", () -> "us-east-1");
        r.add("fiscal.s3.bucket", () -> bucket);
        r.add("fiscal.s3.access-key", () -> SeaweedFsTestBase.ACCESS_KEY);
        r.add("fiscal.s3.secret-key", () -> SeaweedFsTestBase.SECRET_KEY);
        r.add("fiscal.cofre.kek-id", () -> "kek-teste");
        r.add("fiscal.cofre.kek-base64", () -> Base64.getEncoder().encodeToString(new byte[32]));
        r.add("fiscal.nfe.truststore", truststoreWorker::toString);
        r.add("fiscal.nfe.ambientes.homologacao.ligado", () -> "true");
        r.add("fiscal.nfe.ambientes.homologacao.distribuicao-url",
                () -> "https://localhost:" + an.httpsPort() + CAMINHO);
        r.add("fiscal.worker.agendamento.ligado", () -> "false");
        r.add("fiscal.worker.id", () -> idWorker);
        return new AmbienteCaosWorker(schema, an, pfx, bucket, s3);
    }

    void parar() {
        an.stop();
    }

    Jdbi admin() {
        return Jdbi.create(PostgresTestBase.dataSourceNoSchema(schema));
    }

    /** Tenant, empresa, consentimento {@code COLETA_DFE}, certificado no cofre e {@code estado_coleta} apontado. */
    void cadastrarEmpresaComCertificado(CofreDeCertificados cofre, Jdbi jdbi, JdbiEstadoColeta estadoColeta,
                                        java.time.Clock relogio) {
        Jdbi admin = admin();
        long tenant = admin.withHandle(h -> h.createUpdate("insert into tenant (nome) values ('t')")
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
        long empresa = admin.withHandle(h -> h.createUpdate("insert into empresa "
                        + "(tenant_id, cnpj, raiz_cnpj, razao_social, tipo, ambiente, ativo) "
                        + "values (:t, :c, :r, 'Empresa Sintetica', 'EMPRESA', 'HOMOLOGACAO', true)")
                .bind("t", tenant).bind("c", EMPRESA.valor()).bind("r", EMPRESA.valor().substring(0, 8))
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
        admin.useHandle(h -> h.createUpdate("insert into consentimento (tenant_id, empresa_id, finalidade, escopo, "
                        + "concedido_por, concedido_em, evidencia_ref) values (:t, :e, 'COLETA_DFE', 'TOTAL', "
                        + "'operador@escritorio', :em, 'contrato-sintetico-1')")
                .bind("t", tenant).bind("e", empresa)
                .bind("em", Timestamp.from(Instant.now().minus(Duration.ofHours(1)))).execute());
        cofre.guardar(new PedidoGuarda(tenant, empresa, EMPRESA, pfxEmpresa.clone(), SENHA_PFX.clone(),
                "operador@escritorio"));
        estadoColeta.criarSeAusente(new ChaveColeta(FONTE, EMPRESA, Ambiente.HOMOLOGACAO));
        new RotacionarCertificadoUseCase(new JdbiRepositorioCertificados(jdbi), estadoColeta, relogio)
                .executar(tenant, empresa);
    }

    /** Stub: 138 com resNFe + procNFe a partir do NSU 0 (com atraso opcional) e 137 a partir do NSU 2. */
    void stubLoteDeDoisDocumentos(int atrasoMs) {
        String nota = chave(FORNECEDOR, 1);
        String lote = docZip(1, "resNFe_v1.01.xsd", resNFe(nota, FORNECEDOR))
                + docZip(2, "procNFe_v4.00.xsd", procNFe(nota, FORNECEDOR, EMPRESA, List.of()));
        an.stubFor(post(urlEqualTo(CAMINHO)).withRequestBody(containing("<ultNSU>000000000000000</ultNSU>"))
                .willReturn(soap(resposta("138", 2, 3, lote)).withFixedDelay(atrasoMs)));
        an.stubFor(post(urlEqualTo(CAMINHO)).withRequestBody(containing("<ultNSU>000000000000002</ultNSU>"))
                .willReturn(soap(resposta("137", 2, 2, "")).withFixedDelay(atrasoMs)));
    }

    static long escalar(Jdbi admin, String sql) {
        return admin.withHandle(h -> h.createQuery(sql).mapTo(Long.class).one());
    }

    private static ResponseDefinitionBuilder soap(String corpo) {
        return aResponse().withStatus(200).withHeader("Content-Type", "application/soap+xml; charset=utf-8")
                .withBody(corpo);
    }

    private static String docZip(int nsu, String schema, byte[] xml) {
        var saida = new ByteArrayOutputStream();
        try (var gz = new GZIPOutputStream(saida)) {
            gz.write(xml);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return "<docZip NSU=\"" + String.format("%015d", nsu) + "\" schema=\"" + schema + "\">"
                + Base64.getEncoder().encodeToString(saida.toByteArray()) + "</docZip>";
    }

    private static String resposta(String cStat, int ultNsu, int maxNsu, String lote) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<soap:Envelope xmlns:soap=\"" + ContratoDistDfe.NS_SOAP12 + "\"><soap:Body>"
                + "<nfeDistDFeInteresseResponse xmlns=\"" + ContratoDistDfe.NS_WSDL + "\"><nfeDistDFeInteresseResult>"
                + "<retDistDFeInt versao=\"1.01\" xmlns=\"" + ContratoDistDfe.NS_NFE + "\">"
                + "<tpAmb>2</tpAmb><verAplic>1.0</verAplic><cStat>" + cStat + "</cStat>"
                + "<xMotivo>Sintetico</xMotivo><dhResp>2026-12-11T12:00:00-03:00</dhResp>"
                + "<ultNSU>" + String.format("%015d", ultNsu) + "</ultNSU>"
                + "<maxNSU>" + String.format("%015d", maxNsu) + "</maxNSU>"
                + (lote.isEmpty() ? "" : "<loteDistDFeInt>" + lote + "</loteDistDFeInt>")
                + "</retDistDFeInt></nfeDistDFeInteresseResult></nfeDistDFeInteresseResponse>"
                + "</soap:Body></soap:Envelope>";
    }

    private static KeyPair novoPar() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        return g.generateKeyPair();
    }

    private static X509Certificate localhost(KeyPair par) throws Exception {
        X500Name sujeito = new X500Name("CN=localhost");
        var builder = new JcaX509v3CertificateBuilder(sujeito, BigInteger.valueOf(System.nanoTime()).abs(),
                Date.from(DE), Date.from(ATE), sujeito, par.getPublic());
        builder.addExtension(Extension.subjectAlternativeName, false,
                new GeneralNames(new GeneralName(GeneralName.dNSName, "localhost")));
        return new JcaX509CertificateConverter().getCertificate(
                builder.build(new JcaContentSignerBuilder("SHA256withRSA").build(par.getPrivate())));
    }

    private static KeyStore vazio() throws Exception {
        KeyStore ks = KeyStore.getInstance("PKCS12");
        ks.load(null, null);
        return ks;
    }

    private static KeyStore comCertificados(X509Certificate... certificados) throws Exception {
        KeyStore ks = vazio();
        for (int i = 0; i < certificados.length; i++) {
            ks.setCertificateEntry("confiavel-" + i, certificados[i]);
        }
        return ks;
    }

    private static void gravar(KeyStore ks, Path destino, char[] senha) throws Exception {
        try (OutputStream saida = Files.newOutputStream(destino)) {
            ks.store(saida, senha);
        }
    }
}
