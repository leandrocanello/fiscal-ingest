package br.com.doc.ingest.worker.ponta;

import br.com.doc.ingest.domain.cofre.CofreDeCertificados;
import br.com.doc.ingest.infra.postgres.JdbiEstadoColeta;
import br.com.doc.ingest.worker.AplicacaoWorker;
import br.com.doc.ingest.worker.laco.LacoWorker;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static br.com.doc.ingest.worker.ponta.AmbienteCaosWorker.escalar;
import static org.assertj.core.api.Assertions.assertThat;

/** Caos (inv. 5): o bucket some durante a coleta; cursor e ledger não avançam e o ciclo seguinte relê sem perda. */
@SpringBootTest(classes = AplicacaoWorker.class)
@DisplayName("Caos: S3 fora na coleta mantém o cursor parado e a releitura não perde nem duplica (E4-S07, inv. 5)")
class S3ForaNaColetaTest {

    static AmbienteCaosWorker ambiente;

    @DynamicPropertySource
    static void propriedades(DynamicPropertyRegistry r) throws Exception {
        ambiente = AmbienteCaosWorker.subir(r, "worker_caos_s3", "worker-s3");
    }

    @AfterAll
    static void parar() {
        if (ambiente != null) {
            ambiente.parar();
        }
    }

    @Autowired LacoWorker laco;
    @Autowired CofreDeCertificados cofre;
    @Autowired Jdbi jdbi;
    @Autowired JdbiEstadoColeta estadoColeta;
    @Autowired S3Client s3;
    @Autowired Clock relogio;

    @Test
    @DisplayName("bucket removido: nada avança; com o bucket de volta, o próximo ciclo grava tudo uma vez só")
    void s3ForaNaoAvancaCursorERetomaSemPerda() {
        ambiente.cadastrarEmpresaComCertificado(cofre, jdbi, estadoColeta, relogio);
        ambiente.stubLoteDeDoisDocumentos(0);
        Jdbi admin = ambiente.admin();
        String bucket = ambiente.bucket;

        // o S3 "cai" e volta com os mesmos dados (inclusive o .pfx cifrado do cofre, que mora no mesmo bucket)
        Map<String, byte[]> guardados = removerBucket(bucket);
        laco.ciclo(); // falha de gravação: exceção ou FalhaGravacao; o laço não cai

        assertThat(escalar(admin, "select coalesce(ult_nsu, 0) from estado_coleta")).isZero();
        assertThat(escalar(admin, "select count(*) from ledger_nsu")).isZero();
        assertThat(escalar(admin, "select count(*) from outbox")).isZero();
        assertThat(escalar(admin, "select count(*) from documento")).isZero();

        // S3 de volta; o tempo "passa" (lease e pausa de falha vencidos)
        s3.createBucket(CreateBucketRequest.builder().bucket(bucket).build());
        guardados.forEach((chave, bytes) -> s3.putObject(b -> b.bucket(bucket).key(chave),
                RequestBody.fromBytes(bytes)));
        admin.useHandle(h -> h.execute("update estado_coleta set due_at = now(), lease_owner = null, "
                + "lease_ate = null, bloqueado_ate = null"));

        LacoWorker.ResumoCiclo resumo = laco.ciclo();

        assertThat(resumo.reivindicadas()).isEqualTo(1);
        assertThat(resumo.falhas()).isZero();
        assertThat(escalar(admin, "select coalesce(ult_nsu, 0) from estado_coleta")).isEqualTo(2);
        assertThat(escalar(admin, "select count(*) from ledger_nsu")).isEqualTo(2);
        assertThat(escalar(admin, "select count(distinct nsu) from ledger_nsu")).isEqualTo(2);
        assertThat(escalar(admin, "select count(*) from documento")).isEqualTo(1);
        List<S3Object> objetos = s3.listObjectsV2(b -> b.bucket(bucket)).contents().stream()
                .filter(o -> o.key().startsWith("raw/pull/")).toList();
        assertThat(objetos).hasSizeGreaterThanOrEqualTo(4);
    }

    private Map<String, byte[]> removerBucket(String bucket) {
        Map<String, byte[]> guardados = new HashMap<>();
        for (S3Object o : s3.listObjectsV2(b -> b.bucket(bucket)).contents()) {
            guardados.put(o.key(), s3.getObjectAsBytes(b -> b.bucket(bucket).key(o.key())).asByteArray());
            s3.deleteObject(b -> b.bucket(bucket).key(o.key()));
        }
        s3.deleteBucket(b -> b.bucket(bucket));
        return guardados;
    }
}
