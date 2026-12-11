package br.com.doc.ingest.cli;

import br.com.doc.ingest.infra.blob.FabricaClienteS3;
import br.com.doc.ingest.infra.blob.S3Config;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;

import java.io.PrintStream;

/**
 * Parte "S3" do {@code preparar}: cria o bucket se ele não existir. Idempotente. Em falha imprime só o tipo da
 * exceção (a mensagem do SDK pode ecoar endpoint ou chave; inv. 13).
 */
final class PrepararBucket {

    private final S3Config config;
    private final PrintStream saida;
    private final PrintStream erro;

    PrepararBucket(S3Config config, PrintStream saida, PrintStream erro) {
        this.config = config;
        this.saida = saida;
        this.erro = erro;
    }

    int executar() {
        try (S3Client s3 = FabricaClienteS3.criar(config)) {
            if (existe(s3)) {
                saida.println("Bucket já existe: " + config.bucket());
            } else {
                s3.createBucket(CreateBucketRequest.builder().bucket(config.bucket()).build());
                saida.println("Bucket criado: " + config.bucket());
            }
            return 0;
        } catch (RuntimeException e) {
            erro.println("Falha ao preparar o bucket (" + e.getClass().getSimpleName() + ")");
            return 1;
        }
    }

    private boolean existe(S3Client s3) {
        try {
            s3.headBucket(HeadBucketRequest.builder().bucket(config.bucket()).build());
            return true;
        } catch (NoSuchBucketException e) {
            return false;
        }
    }
}
