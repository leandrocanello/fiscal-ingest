package br.com.doc.ingest.worker.ponta;

import br.com.doc.ingest.adapter.nfe.soap.ContratoDistDfe;
import br.com.doc.ingest.certvault.GeradorCertificadoDeTeste;
import br.com.doc.ingest.certvault.GeradorCertificadoDeTeste.CertificadoTitular;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.cofre.CofreDeCertificados;
import br.com.doc.ingest.domain.cofre.PedidoGuarda;
import br.com.doc.ingest.domain.cofre.ResultadoGuarda;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.usecase.DesfechoRotacao;
import br.com.doc.ingest.domain.usecase.RotacionarCertificadoUseCase;
import br.com.doc.ingest.infra.blob.SeaweedFsTestBase;
import br.com.doc.ingest.infra.postgres.JdbiEstadoColeta;
import br.com.doc.ingest.infra.postgres.JdbiRepositorioCertificados;
import br.com.doc.ingest.infra.postgres.Migracoes;
import br.com.doc.ingest.infra.postgres.PostgresTestBase;
import br.com.doc.ingest.infra.postgres.UsuarioAppCatalogo;
import br.com.doc.ingest.worker.AplicacaoWorker;
import br.com.doc.ingest.worker.laco.LacoWorker;
import com.github.tomakehurst.wiremock.WireMockServer;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Object;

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
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.GZIPOutputStream;

import static br.com.doc.ingest.worker.ponta.XmlSinteticoDfe.chave;
import static br.com.doc.ingest.worker.ponta.XmlSinteticoDfe.procNFe;
import static br.com.doc.ingest.worker.ponta.XmlSinteticoDfe.resNFe;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Coleta de ponta a ponta com a composição real do worker (E4-S07): {@code laco.ciclo()} reivindica o CNPJ,
 * abre o certificado pelo cofre, chama o {@code NfeNacionalAdapter} por mTLS contra um WireMock HTTPS que
 * <b>exige</b> certificado de cliente (inv. 14), grava o bruto no SeaweedFS, avança o cursor no Postgres e
 * publica a outbox até o catálogo. Certificados, chaves e XML são sintéticos e só existem em pasta temporária.
 */
@SpringBootTest(classes = AplicacaoWorker.class)
@DisplayName("Coleta ponta a ponta no worker real com o AN simulado por WireMock mTLS (E4-S07)")
class ColetaPontaAPontaWorkerTest {

    static final String SCHEMA = "worker_ponta";
    static final String CAMINHO = "/ws/NFeDistribuicaoDFe/NFeDistribuicaoDFe.asmx";
    static final FonteId FONTE = new FonteId("NFE_AN");
    static final Cnpj EMPRESA = new Cnpj("55555555000191");
    static final Cnpj FORNECEDOR = new Cnpj("66666666000191");
    static final char[] SENHA_PFX = "senha-pfx-sintetica".toCharArray();
    static final String SENHA_SERVIDOR = "senha-servidor-sintetica";
    static final Instant DE = Instant.now().minus(Duration.ofDays(1));
    static final Instant ATE = Instant.now().plus(Duration.ofDays(200));

    static GeradorCertificadoDeTeste gerador;
    static byte[] pfxEmpresa;
    static WireMockServer an;

    @DynamicPropertySource
    static void propriedades(DynamicPropertyRegistry r) throws Exception {
        Path pasta = Files.createTempDirectory("worker-ponta");
        gerador = new GeradorCertificadoDeTeste(DE, ATE);
        CertificadoTitular titular = gerador.titular(EMPRESA.valor());
        pfxEmpresa = gerador.pfxModerno(titular, SENHA_PFX.clone());

        // servidor: "localhost" autoassinado; confia na cadeia sintética e exige certificado de cliente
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

        an = new WireMockServer(options()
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

        // cliente (FISCAL_TRUSTSTORE): a raiz sintética (o cofre valida a cadeia) e o servidor do WireMock (mTLS)
        Path truststoreWorker = pasta.resolve("truststore-worker.p12");
        gravar(comCertificados(gerador.raiz(), certServidor), truststoreWorker, new char[0]);

        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = PostgresTestBase.dataSourceNoSchema(SCHEMA);
        Migracoes.aplicar(ds);
        UsuarioAppCatalogo.jdbi(Jdbi.create(ds), SCHEMA);
        String url = ((PGSimpleDataSource) PostgresTestBase.dataSource()).getUrl();
        String urlNoSchema = url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA;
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
        r.add("fiscal.worker.id", () -> "worker-ponta");
    }

    @AfterAll
    static void pararAn() {
        if (an != null) {
            an.stop();
        }
    }

    @Autowired LacoWorker laco;
    @Autowired CofreDeCertificados cofre;
    @Autowired Jdbi jdbi;
    @Autowired JdbiEstadoColeta estadoColeta;
    @Autowired S3Client s3;
    @Autowired Clock relogio;
    @Value("${fiscal.s3.bucket}") String bucket;

    @Test
    @DisplayName("um ciclo: 138 com resNFe + procNFe, depois 137 → ledger, blobs, outbox, catálogo e bloqueio")
    void umCicloColetaGravaPublicaECataloga() {
        Jdbi admin = Jdbi.create(PostgresTestBase.dataSourceNoSchema(SCHEMA));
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

        var guarda = cofre.guardar(new PedidoGuarda(tenant, empresa, EMPRESA, pfxEmpresa.clone(),
                SENHA_PFX.clone(), "operador@escritorio"));
        assertThat(guarda).isInstanceOf(ResultadoGuarda.Guardado.class);
        ChaveColeta chaveColeta = new ChaveColeta(FONTE, EMPRESA, Ambiente.HOMOLOGACAO);
        estadoColeta.criarSeAusente(chaveColeta);
        var rotacao = new RotacionarCertificadoUseCase(new JdbiRepositorioCertificados(jdbi), estadoColeta, relogio)
                .executar(tenant, empresa);
        assertThat(rotacao.porChave()).containsEntry(chaveColeta, new DesfechoRotacao.Trocada());

        String nota = chave(FORNECEDOR, 1);
        String lote = docZip(1, "resNFe_v1.01.xsd", resNFe(nota, FORNECEDOR))
                + docZip(2, "procNFe_v4.00.xsd", procNFe(nota, FORNECEDOR, EMPRESA, List.of()));
        an.stubFor(post(urlEqualTo(CAMINHO)).withRequestBody(containing("<ultNSU>000000000000000</ultNSU>"))
                .willReturn(soap(resposta("138", 2, 3, lote))));
        an.stubFor(post(urlEqualTo(CAMINHO)).withRequestBody(containing("<ultNSU>000000000000002</ultNSU>"))
                .willReturn(soap(resposta("137", 2, 2, ""))));
        long ultNsuInicial = escalar(admin, "select coalesce(ult_nsu, 0) from estado_coleta");

        LacoWorker.ResumoCiclo resumo = laco.ciclo();

        assertThat(resumo.reivindicadas()).isEqualTo(1);
        assertThat(resumo.falhas()).isZero();
        // AN: exatamente 2 requisições, ambas com handshake mTLS (o servidor recusa quem não apresenta certificado)
        an.verify(2, postRequestedFor(urlEqualTo(CAMINHO)));
        assertThat(escalar(admin, "select count(*) from ledger_nsu")).isEqualTo(2);
        assertThat(escalar(admin, "select coalesce(ult_nsu, 0) from estado_coleta"))
                .isEqualTo(2).isGreaterThanOrEqualTo(ultNsuInicial);
        assertThat(escalar(admin, "select count(*) from estado_coleta where bloqueado_ate > now()")).isEqualTo(1);
        assertThat(escalar(admin, "select count(*) from outbox where topico = 'docs.coletados'")).isPositive();
        assertThat(escalar(admin, "select count(*) from outbox where publicado_em is null")).isZero();
        assertThat(escalar(admin, "select count(*) from documento")).isEqualTo(1);
        String situacao = admin.withHandle(h -> h.createQuery("select situacao from documento")
                .mapTo(String.class).one());
        assertThat(situacao).isEqualTo("AUTORIZADA");

        // SeaweedFS: 2 envelopes + 2 docs, cada chave com o sha256 do próprio conteúdo (inv. 7)
        List<S3Object> objetos = s3.listObjectsV2(b -> b.bucket(bucket)).contents().stream()
                .filter(o -> o.key().startsWith("raw/pull/")).toList();
        assertThat(objetos).hasSizeGreaterThanOrEqualTo(4);
        for (S3Object o : objetos) {
            byte[] conteudo = s3.getObjectAsBytes(b -> b.bucket(bucket).key(o.key())).asByteArray();
            assertThat(o.key()).contains(sha256(conteudo));
        }
    }

    // ===== apoio =====

    private static long escalar(Jdbi admin, String sql) {
        return admin.withHandle(h -> h.createQuery(sql).mapTo(Long.class).one());
    }

    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder soap(String corpo) {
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

    /** Envelope SOAP 1.2 do retDistDFeInt (molde do {@code RespostasDistDfeDeTeste} do adapter). */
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

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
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
