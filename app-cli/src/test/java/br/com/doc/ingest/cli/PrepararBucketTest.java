package br.com.doc.ingest.cli;

import br.com.doc.ingest.infra.blob.FabricaClienteS3;
import br.com.doc.ingest.infra.blob.S3Config;
import br.com.doc.ingest.infra.blob.SeaweedFsTestBase;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ListBucketsRequest;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URI;
import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** E4-S08: `preparar` (parte S3) cria o bucket se não existir. */
class PrepararBucketTest extends SeaweedFsTestBase {

    private final ByteArrayOutputStream bufSaida = new ByteArrayOutputStream();
    private final ByteArrayOutputStream bufErro = new ByteArrayOutputStream();

    private S3Config config(URI endpoint, String bucket) {
        return new S3Config(endpoint, "us-east-1", bucket, ACCESS_KEY, SECRET_KEY.toCharArray(),
                Duration.ofSeconds(1), Duration.ofSeconds(3));
    }

    private int executar(S3Config config) {
        return new PrepararBucket(config, new PrintStream(bufSaida), new PrintStream(bufErro)).executar();
    }

    private boolean existe(String bucket) {
        try (S3Client s3 = novoCliente()) {
            return s3.listBuckets(ListBucketsRequest.builder().build()).buckets().stream()
                    .anyMatch(b -> b.name().equals(bucket));
        }
    }

    @Test
    void criaOBucketQuandoNaoExiste() {
        String bucket = "prep-" + UUID.randomUUID();
        assertThat(existe(bucket)).isFalse();

        assertThat(executar(config(endpoint(), bucket))).isZero();

        assertThat(existe(bucket)).isTrue();
        assertThat(bufSaida.toString()).contains(bucket);
    }

    @Test
    void comOBucketJaCriadoNaoFazNada() {
        String bucket = "prep-" + UUID.randomUUID();
        assertThat(executar(config(endpoint(), bucket))).isZero();
        assertThat(executar(config(endpoint(), bucket))).isZero();

        assertThat(existe(bucket)).isTrue();
        assertThat(bufSaida.toString()).contains("já existe");
    }

    @Test
    void comS3ForaSaiComUmESemVazarAChave() {
        S3Config fora = config(URI.create("http://127.0.0.1:1"), "prep-fora");

        assertThat(executar(fora)).isEqualTo(1);

        String tudo = bufSaida + bufErro.toString();
        assertThat(tudo).doesNotContain(SECRET_KEY).doesNotContain(ACCESS_KEY);
        assertThat(bufErro.toString()).contains("Falha");
    }
}
