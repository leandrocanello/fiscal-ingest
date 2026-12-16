package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.push.CanalRecebimento;
import br.com.doc.ingest.domain.push.FalhaRecebimentoException;
import br.com.doc.ingest.domain.push.NovoRecebimento;
import br.com.doc.ingest.domain.push.RecebimentoRegistrado;
import br.com.doc.ingest.domain.push.Recebimentos;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.io.StringWriter;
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

/** {@code JdbiRecebimentos} contra Postgres real, como usuário sem superuser (a RLS vale). */
class JdbiRecebimentosTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final Instant AGORA = Instant.parse("2026-12-10T15:00:00Z");
    private static final Instant DEPOIS = AGORA.plusSeconds(86_400);

    private Jdbi admin;
    private Recebimentos recebimentos;
    private long tenant;
    private long agente;

    @BeforeEach
    void prepara() {
        String schema = "jdbi_recebimentos_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        recebimentos = new JdbiRecebimentos(new TransacaoPorTenant(UsuarioAppCatalogo.jdbi(admin, schema)));
        tenant = admin.withHandle(h -> h.createUpdate("insert into tenant (nome) values ('t')")
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
        agente = admin.withHandle(h -> h.createUpdate("insert into agente (tenant_id, nome, status, credencial_hash, ativado_em) "
                        + "values (:t, 'agente', 'ATIVO', :h, now())")
                .bind("t", tenant).bind("h", "f".repeat(64))
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    private static BlobRef blob(String sha) {
        return new BlobRef("raw/push/1/2026/12/10/" + sha + ".bin", sha);
    }

    private NovoRecebimento pedido(String sha, Instant quando) {
        return new NovoRecebimento(tenant, CanalRecebimento.AGENTE, agente, blob(sha), 1234,
                "nota.xml", "D:\\ERP\\XML", quando);
    }

    private List<Map<String, Object>> outbox() {
        return admin.withHandle(h -> h.createQuery(
                        "select topico, chave, versao_schema, chave_idempotencia, payload::text as payload, criado_em "
                                + "from outbox order by id")
                .mapToMap().list());
    }

    private long contarRecebimentos() {
        return admin.withHandle(h -> h.createQuery("select count(*) from recebimento").mapTo(Long.class).one());
    }

    @Test
    void registraRecebimentoEMensagemNaMesmaTransacao() {
        String sha = "a".repeat(64);

        RecebimentoRegistrado r = recebimentos.registrar(pedido(sha, AGORA));

        assertThat(r.novo()).isTrue();
        assertThat(r.id()).isPositive();
        assertThat(r.tenantId()).isEqualTo(tenant);
        assertThat(r.canal()).isEqualTo(CanalRecebimento.AGENTE);
        assertThat(r.blob()).isEqualTo(blob(sha));
        assertThat(r.tamanho()).isEqualTo(1234);
        assertThat(r.recebidoEm()).isEqualTo(AGORA);

        Map<String, Object> linha = admin.withHandle(h -> h.createQuery(
                        "select tenant_id, canal, agente_id, sha256, blob_ref, nome_original, caminho_origem, tamanho "
                                + "from recebimento where id = :id")
                .bind("id", r.id()).mapToMap().one());
        assertThat(linha).containsEntry("tenant_id", tenant).containsEntry("canal", "AGENTE")
                .containsEntry("agente_id", agente).containsEntry("sha256", sha)
                .containsEntry("blob_ref", blob(sha).chave()).containsEntry("nome_original", "nota.xml")
                .containsEntry("caminho_origem", "D:\\ERP\\XML").containsEntry("tamanho", 1234L);

        List<Map<String, Object>> mensagens = outbox();
        assertThat(mensagens).hasSize(1);
        Map<String, Object> m = mensagens.get(0);
        assertThat(m).containsEntry("topico", "push.recebidos")
                .containsEntry("chave", Long.toString(tenant))
                .containsEntry("versao_schema", 1)
                .containsEntry("chave_idempotencia", "recebimento:" + r.id());
        String payload = (String) m.get("payload");
        assertThat(payload)
                .contains("\"recebimento_id\": " + r.id())
                .contains("\"tenant_id\": " + tenant)
                .contains("\"canal\": \"AGENTE\"")
                .contains("\"sha256\": \"" + sha + "\"")
                .contains("\"blob_chave\": \"" + blob(sha).chave() + "\"")
                .doesNotContain("nota.xml", "ERP");
    }

    @Test
    void reenvioDoMesmoSha256DevolveOExistenteSemNovaMensagem() {
        String sha = "b".repeat(64);
        RecebimentoRegistrado primeiro = recebimentos.registrar(pedido(sha, AGORA));

        RecebimentoRegistrado segundo = recebimentos.registrar(new NovoRecebimento(tenant, CanalRecebimento.AGENTE,
                agente, new BlobRef("raw/push/1/2026/12/11/" + sha + ".bin", sha), 1234, "outro.xml", null, DEPOIS));

        assertThat(segundo.novo()).isFalse();
        assertThat(segundo.id()).isEqualTo(primeiro.id());
        assertThat(segundo.blob()).isEqualTo(primeiro.blob());
        assertThat(segundo.recebidoEm()).isEqualTo(AGORA);
        assertThat(contarRecebimentos()).isEqualTo(1);
        assertThat(outbox()).hasSize(1);
    }

    @Test
    void oitoThreadsComOMesmoSha256GravamUmaLinhaEUmaMensagem() throws Exception {
        String sha = "c".repeat(64);
        int threads = 8;
        var largada = new CountDownLatch(1);
        List<Future<RecebimentoRegistrado>> futuros = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                futuros.add(pool.submit(() -> {
                    largada.await();
                    return recebimentos.registrar(pedido(sha, AGORA));
                }));
            }
            largada.countDown();
            List<RecebimentoRegistrado> resultados = new ArrayList<>();
            for (Future<RecebimentoRegistrado> f : futuros) {
                resultados.add(f.get());
            }
            assertThat(resultados).filteredOn(RecebimentoRegistrado::novo).hasSize(1);
            assertThat(resultados).extracting(RecebimentoRegistrado::id).containsOnly(resultados.get(0).id());
        }
        assertThat(contarRecebimentos()).isEqualTo(1);
        assertThat(outbox()).hasSize(1);
    }

    @Test
    void falhaNaoExpoeParametrosNemGravaNada() {
        admin.useHandle(h -> h.execute("revoke insert on outbox from fiscal_app"));

        var falha = catchThrowableOfType(FalhaRecebimentoException.class,
                () -> recebimentos.registrar(pedido("d".repeat(64), AGORA)));

        assertThat(falha.codigo()).isEqualTo("42501");
        assertThat(falha.getCause()).isNull();
        var pilha = new StringWriter();
        falha.printStackTrace(new PrintWriter(pilha));
        assertThat(pilha.toString()).doesNotContain("ERP", "nota.xml", "d".repeat(64));
        assertThat(contarRecebimentos()).isZero();
    }
}
