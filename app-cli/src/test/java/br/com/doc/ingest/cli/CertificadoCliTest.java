package br.com.doc.ingest.cli;

import br.com.doc.ingest.certvault.ConfiancaIcp;
import br.com.doc.ingest.certvault.GeradorCertificadoDeTeste;
import br.com.doc.ingest.certvault.KekLocal;
import br.com.doc.ingest.infra.blob.S3BlobStore;
import br.com.doc.ingest.infra.blob.SeaweedFsTestBase;
import br.com.doc.ingest.infra.postgres.Migracoes;
import br.com.doc.ingest.infra.postgres.PostgresTestBase;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sql.DataSource;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** E4-S08: `certificado` da CLI (§7.4; inv. 1 e 13). KEK por construtor; .pfx sintético. */
class CertificadoCliTest extends PostgresTestBase {

    private static final String SCHEMA = "cli_certificado";
    private static final String CNPJ = "11222333000181";
    private static final char[] SENHA = "senha-sintetica-123".toCharArray();

    private static DataSource ds;
    private static Jdbi jdbi;
    private static final Clock RELOGIO = Clock.systemUTC();
    private static final GeradorCertificadoDeTeste GERADOR = new GeradorCertificadoDeTeste(
            Instant.now().minus(Duration.ofDays(30)), Instant.now().plus(Duration.ofDays(300)));

    @TempDir Path tmp;

    private final ByteArrayOutputStream bufSaida = new ByteArrayOutputStream();
    private final ByteArrayOutputStream bufErro = new ByteArrayOutputStream();

    @BeforeAll
    static void preparar() {
        ds = dataSourceNoSchema(SCHEMA);
        Migracoes.aplicar(ds);
        jdbi = Jdbi.create(ds);
    }

    private PrintStream saida() {
        return new PrintStream(bufSaida);
    }

    private long tenant(String nome) {
        bufSaida.reset();
        new ComandoTenant(ds, saida(), new PrintStream(bufErro)).executar(Argumentos.interpretar("tenant",
                List.of("--nome", nome)));
        return Long.parseLong(bufSaida.toString().trim());
    }

    private long empresa(long tenant, String cnpj) {
        bufSaida.reset();
        new ComandoEmpresa(ds, saida(), new PrintStream(bufErro)).executar(Argumentos.interpretar("empresa",
                List.of("--tenant", Long.toString(tenant), "--cnpj", cnpj, "--razao-social", "Emp",
                        "--tipo", "EMPRESA", "--ambiente", "HOMOLOGACAO")));
        return Long.parseLong(bufSaida.toString().trim());
    }

    private Path pfx(String cnpj, char[] senha) throws Exception {
        Path arquivo = tmp.resolve("c-" + cnpj + ".pfx");
        Files.write(arquivo, GERADOR.pfxModerno(GERADOR.titular(cnpj), senha));
        return arquivo;
    }

    private int certificar(long tenant, long empresa, Path pfx, char[] senha) {
        bufSaida.reset();
        bufErro.reset();
        var kek = new KekLocal("k1", Map.of("k1", new byte[32]));
        var comando = new ComandoCertificado(ds, new ConfiancaIcp(Set.of(GERADOR.raiz()),
                List.of(GERADOR.intermediaria())), kek,
                new S3BlobStore(SeaweedFsTestBase.novoCliente(), bucket()), RELOGIO, senha::clone, saida(),
                new PrintStream(bufErro));
        return comando.executar(Argumentos.interpretar("certificado", List.of("--tenant", Long.toString(tenant),
                "--empresa", Long.toString(empresa), "--pfx", pfx.toString(), "--operador", "op@x")));
    }

    private static String bucketNome;

    private static synchronized String bucket() {
        if (bucketNome == null) {
            try (var s3 = SeaweedFsTestBase.novoCliente()) {
                bucketNome = SeaweedFsTestBase.novoBucket(s3);
            }
        }
        return bucketNome;
    }

    private long escalar(String sql) {
        return jdbi.withHandle(h -> h.createQuery(sql).mapTo(Long.class).one());
    }

    @Test
    void guardaCriaEstadoColetaERotaciona() throws Exception {
        long t = tenant("TC1");
        long e = empresa(t, CNPJ);

        assertThat(certificar(t, e, pfx(CNPJ, SENHA), SENHA)).isZero();

        assertThat(escalar("select count(*) from certificado where titular_empresa_id = " + e)).isEqualTo(1);
        assertThat(escalar("select certificado_id from estado_coleta where cnpj_consultado = '" + CNPJ + "'"))
                .isPositive();
        String s = bufSaida.toString();
        assertThat(s).containsIgnoringCase("fingerprint").containsIgnoringCase("validade")
                .containsIgnoringCase("rota");
    }

    @Test
    void rodarDuasVezesNaoMexeNoCursorNemNaVersao() throws Exception {
        String cnpj = "45723174000110";
        long t = tenant("TC2");
        long e = empresa(t, cnpj);
        Path arquivo = pfx(cnpj, SENHA);
        assertThat(certificar(t, e, arquivo, SENHA)).isZero();
        long versao = escalar("select versao from estado_coleta where cnpj_consultado = '" + cnpj + "'");
        long ult = escalar("select coalesce(ult_nsu, 0) from estado_coleta where cnpj_consultado = '" + cnpj + "'");

        assertThat(certificar(t, e, arquivo, SENHA)).isZero();

        assertThat(escalar("select versao from estado_coleta where cnpj_consultado = '" + cnpj + "'"))
                .isEqualTo(versao);
        assertThat(escalar("select coalesce(ult_nsu, 0) from estado_coleta where cnpj_consultado = '" + cnpj + "'"))
                .isEqualTo(ult);
        assertThat(escalar("select count(*) from certificado where titular_empresa_id = " + e)).isEqualTo(1);
    }

    @Test
    void senhaErradaSaiComUmSemGravarNada() throws Exception {
        String cnpj = "11444777000161";
        long t = tenant("TC3");
        long e = empresa(t, cnpj);
        Path arquivo = pfx(cnpj, SENHA);

        assertThat(certificar(t, e, arquivo, "errada".toCharArray())).isEqualTo(1);

        assertThat(escalar("select count(*) from certificado where titular_empresa_id = " + e)).isZero();
        assertThat(bufErro.toString()).contains("SENHA_INCORRETA").doesNotContain("errada");
    }

    @Test
    void cnpjDivergenteSaiComUm() throws Exception {
        String cnpj = "11444777000161";
        long t = tenant("TC4");
        long e = empresa(t, cnpj);

        assertThat(certificar(t, e, pfx("45723174000110", SENHA), SENHA)).isEqualTo(1);

        assertThat(bufErro.toString()).contains("CNPJ_DIVERGENTE");
        assertThat(escalar("select count(*) from certificado where titular_empresa_id = " + e)).isZero();
    }

    @Test
    void senhaNoArgvERecusadaComDois() {
        var cli = new ClienteCli(Map.of(), saida(), new PrintStream(bufErro));
        assertThat(cli.executar("certificado", "--tenant", "1", "--empresa", "1", "--pfx", "x", "--operador", "o",
                "--senha", "abc")).isEqualTo(2);
    }

    @Test
    void saidaNaoTrazSenhaNemBase64DoPfx() throws Exception {
        String cnpj = "34028316000103";
        long t = tenant("TC5");
        long e = empresa(t, cnpj);
        Path arquivo = pfx(cnpj, SENHA);

        certificar(t, e, arquivo, SENHA);

        String tudo = bufSaida + bufErro.toString();
        assertThat(tudo).doesNotContain(new String(SENHA))
                .doesNotContain(Base64.getEncoder().encodeToString(Files.readAllBytes(arquivo)));
    }
}
