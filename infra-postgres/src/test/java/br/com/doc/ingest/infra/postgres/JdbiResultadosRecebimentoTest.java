package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.push.FalhaRecebimentoException;
import br.com.doc.ingest.domain.push.RejeicaoRecebimento;
import br.com.doc.ingest.domain.push.ResultadosRecebimento;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/** {@code JdbiResultadosRecebimento} contra Postgres real, como usuário sem superuser (a RLS vale). */
class JdbiResultadosRecebimentoTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final Instant AGORA = Instant.parse("2026-12-11T10:00:00Z");

    private Jdbi admin;
    private ResultadosRecebimento resultados;
    private long tenantA;
    private long tenantB;
    private long recebimentoA;

    @BeforeEach
    void prepara() {
        String schema = "jdbi_resultados_recebimento_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        resultados = new JdbiResultadosRecebimento(new TransacaoPorTenant(UsuarioAppCatalogo.jdbi(admin, schema)));
        tenantA = novoTenant("a");
        tenantB = novoTenant("b");
        recebimentoA = novoRecebimento(tenantA, "a".repeat(64));
    }

    private long novoTenant(String nome) {
        return admin.withHandle(h -> h.createUpdate("insert into tenant (nome) values (:n)").bind("n", nome)
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    private long novoRecebimento(long tenant, String sha) {
        return admin.withHandle(h -> h.createUpdate("""
                        insert into recebimento (tenant_id, canal, sha256, blob_ref, tamanho, recebido_em)
                        values (:t, 'UPLOAD', :sha, :ref, 10, :em)
                        """)
                .bind("t", tenant).bind("sha", sha).bind("ref", "raw/push/x/" + sha + ".bin")
                .bind("em", Timestamp.from(AGORA))
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    private List<Map<String, Object>> linhas() {
        return admin.withHandle(h -> h.createQuery(
                        "select tenant_id, recebimento_id, status, motivo, ocorrido_em from recebimento_resultado")
                .mapToMap().list());
    }

    @Test
    void rejeitarGravaResultadoRejeitadoComMotivo() {
        boolean gravou = resultados.rejeitar(new RejeicaoRecebimento(tenantA, recebimentoA, "XML_INSEGURO", AGORA));

        assertThat(gravou).isTrue();
        assertThat(linhas()).singleElement().satisfies(l -> {
            assertThat(l).containsEntry("tenant_id", tenantA).containsEntry("recebimento_id", recebimentoA)
                    .containsEntry("status", "REJEITADO").containsEntry("motivo", "XML_INSEGURO");
            assertThat(((Timestamp) l.get("ocorrido_em")).toInstant()).isEqualTo(AGORA);
        });
    }

    @Test
    void segundaRejeicaoDoMesmoRecebimentoDevolveFalseEUmaLinhaSo() {
        resultados.rejeitar(new RejeicaoRecebimento(tenantA, recebimentoA, "XML_INSEGURO", AGORA));

        boolean gravou = resultados.rejeitar(
                new RejeicaoRecebimento(tenantA, recebimentoA, "ZIP_BOMBA", AGORA.plusSeconds(60)));

        assertThat(gravou).isFalse();
        assertThat(linhas()).singleElement().satisfies(l -> assertThat(l).containsEntry("motivo", "XML_INSEGURO"));
    }

    @Test
    void oitoThreadsRejeitandoOMesmoRecebimentoGravamUmaLinha() throws Exception {
        int threads = 8;
        var largada = new CountDownLatch(1);
        List<Future<Boolean>> futuros = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                futuros.add(pool.submit(() -> {
                    largada.await();
                    return resultados.rejeitar(new RejeicaoRecebimento(tenantA, recebimentoA, "ZIP_BOMBA", AGORA));
                }));
            }
            largada.countDown();
            List<Boolean> gravados = new ArrayList<>();
            for (Future<Boolean> f : futuros) {
                gravados.add(f.get());
            }
            assertThat(gravados).filteredOn(Boolean::booleanValue).hasSize(1);
        }
        assertThat(linhas()).hasSize(1);
    }

    @Test
    void tenantBNaoGravaRejeicaoParaRecebimentoDeA() {
        var falha = catchThrowableOfType(FalhaRecebimentoException.class,
                () -> resultados.rejeitar(new RejeicaoRecebimento(tenantB, recebimentoA, "XML_INSEGURO", AGORA)));

        assertThat(falha).isNotNull();
        assertThat(falha.getCause()).isNull();
        assertThat(linhas()).isEmpty();
    }
}
