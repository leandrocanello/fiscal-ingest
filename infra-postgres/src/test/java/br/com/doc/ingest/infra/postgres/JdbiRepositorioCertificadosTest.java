package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.cofre.FalhaRepositorioCertificadosException;
import br.com.doc.ingest.domain.cofre.NovoCertificado;
import br.com.doc.ingest.domain.model.Cnpj;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/** Falhas do {@code JdbiRepositorioCertificados} não vazam metadado do certificado (inv. 13). */
class JdbiRepositorioCertificadosTest extends PostgresTestBase {

    private static final String FINGERPRINT = "9f8e7d6c5b4a3210".repeat(4);
    private static final String CHAVE_PFX = "cofre/segredo-chave-pfx.env";
    private static final String CHAVE_SENHA = "cofre/segredo-chave-senha.env";

    @Test
    void falhaNaoVazaFingerprintNemReferencia() {
        String schema = "jdbi_repo_cert_falha";
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        Jdbi admin = Jdbi.create(ds);
        long tenant = admin.withHandle(CertificadoRlsTest::novoTenant);
        var repositorio = new JdbiRepositorioCertificados(UsuarioAppCatalogo.jdbi(admin, schema));
        Instant t = Instant.parse("2026-01-01T00:00:00Z");
        var novo = new NovoCertificado(tenant, 987_654_321L, new Cnpj("11222333000181"), FINGERPRINT,
                new BlobRef(CHAVE_PFX, "1".repeat(64)), new BlobRef(CHAVE_SENHA, "2".repeat(64)),
                t, t.plusSeconds(86_400), t, "operador");

        var falha = catchThrowableOfType(FalhaRepositorioCertificadosException.class,
                () -> repositorio.registrarSeAusente(novo));

        assertThat(falha).isNotNull();
        assertThat(falha.getCause()).isNull();
        assertThat(falha.codigo()).isEqualTo("23503");
        String texto = pilha(falha);
        assertThat(texto).doesNotContain(FINGERPRINT, CHAVE_PFX, CHAVE_SENHA, "1".repeat(64), "insert", "987654321");
    }

    private static String pilha(Throwable falha) {
        var saida = new StringWriter();
        falha.printStackTrace(new PrintWriter(saida));
        return saida.toString();
    }
}
