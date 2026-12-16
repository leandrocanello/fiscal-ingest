package br.com.doc.ingest.infra.postgres;

import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Restrições de {@code agente}, {@code recebimento} e {@code recebimento_resultado} (V20, §8, DA-71, inv. 6 e 7).
 * Roda como superuser, em schema próprio.
 */
class RecebimentoEsquemaTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();

    private Jdbi jdbi;
    private long tenantA;
    private long tenantB;
    private long agenteA;

    @BeforeEach
    void prepara() {
        DataSource ds = dataSourceNoSchema("recebimento_esquema_" + CONTADOR.incrementAndGet());
        Migracoes.aplicar(ds);
        jdbi = Jdbi.create(ds);
        tenantA = jdbi.withHandle(RecebimentoEsquemaTest::novoTenant);
        tenantB = jdbi.withHandle(RecebimentoEsquemaTest::novoTenant);
        agenteA = novoAgente(tenantA, "1".repeat(64));
    }

    private static long novoTenant(Handle h) {
        return h.createUpdate("insert into tenant (nome) values ('t')")
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
    }

    private long novoAgente(long tenant, String hash) {
        return jdbi.withHandle(h -> h.createUpdate("insert into agente (tenant_id, nome, status, credencial_hash, ativado_em) "
                        + "values (:t, 'agente', 'ATIVO', :h, now())")
                .bind("t", tenant).bind("h", hash)
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    private long receber(long tenant, String canal, Long agente, String sha) {
        return jdbi.withHandle(h -> h.createUpdate("insert into recebimento "
                        + "(tenant_id, canal, agente_id, sha256, blob_ref, nome_original, caminho_origem, tamanho, recebido_em) "
                        + "values (:t, :c, :a, :s, :b, 'nota.xml', 'D:/ERP/XML', 10, now())")
                .bind("t", tenant).bind("c", canal).bind("a", agente).bind("s", sha)
                .bind("b", "raw/push/" + tenant + "/2026/12/10/" + sha + ".bin")
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    private void resultado(long tenant, long recebimento, String status, String motivo) {
        jdbi.useHandle(h -> h.createUpdate("insert into recebimento_resultado (tenant_id, recebimento_id, status, motivo, ocorrido_em) "
                        + "values (:t, :r, :s, :m, now())")
                .bind("t", tenant).bind("r", recebimento).bind("s", status).bind("m", motivo).execute());
    }

    private void executar(String sql) {
        jdbi.useHandle(h -> h.execute(sql));
    }

    private long conta(String tabela) {
        return jdbi.withHandle(h -> h.createQuery("select count(*) from " + tabela).mapTo(Long.class).one());
    }

    private boolean papelTem(String tabela, String privilegio) {
        return jdbi.withHandle(h -> h.createQuery("select has_table_privilege('fiscal_app', :t, :p)")
                .bind("t", tabela).bind("p", privilegio).mapTo(Boolean.class).one());
    }

    @Test
    void aceitaRecebimentoDeAgenteComResultado() {
        long id = receber(tenantA, "AGENTE", agenteA, "a".repeat(64));

        assertThatCode(() -> resultado(tenantA, id, "REJEITADO", "XML_INSEGURO")).doesNotThrowAnyException();
        assertThat(conta("recebimento")).isEqualTo(1);
        assertThat(conta("recebimento_resultado")).isEqualTo(1);
    }

    @Test
    void segundoRecebimentoDoMesmoSha256NoTenantEhRecusado() {
        receber(tenantA, "AGENTE", agenteA, "a".repeat(64));

        assertThatThrownBy(() -> receber(tenantA, "AGENTE", agenteA, "a".repeat(64)))
                .hasMessageContaining("duplicate key");
        assertThatCode(() -> receber(tenantB, "UPLOAD", null, "a".repeat(64))).doesNotThrowAnyException();
    }

    @Test
    void updateEDeleteEmRecebimentoEResultadoSaoRecusados() {
        long id = receber(tenantA, "AGENTE", agenteA, "a".repeat(64));
        resultado(tenantA, id, "REJEITADO", "ZIP_BOMBA");

        assertThatThrownBy(() -> executar("update recebimento set blob_ref = 'outro'")).hasMessageContaining("append-only");
        assertThatThrownBy(() -> executar("delete from recebimento")).hasMessageContaining("append-only");
        assertThatThrownBy(() -> executar("update recebimento_resultado set status = 'ACEITO'"))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> executar("delete from recebimento_resultado")).hasMessageContaining("append-only");

        assertThat(conta("recebimento")).isEqualTo(1);
        assertThat(conta("recebimento_resultado")).isEqualTo(1);
    }

    @Test
    void papelDaAplicacaoSoLeEInsereRecebimentoEResultadoEAgente() {
        for (String tabela : new String[] {"recebimento", "recebimento_resultado"}) {
            assertThat(papelTem(tabela, "SELECT")).as(tabela).isTrue();
            assertThat(papelTem(tabela, "INSERT")).as(tabela).isTrue();
            assertThat(papelTem(tabela, "UPDATE")).as(tabela).isFalse();
            assertThat(papelTem(tabela, "DELETE")).as(tabela).isFalse();
            assertThat(papelTem(tabela, "TRUNCATE")).as(tabela).isFalse();
        }
        // V28 (E5-S09): a emissão do código insere agente; o update é só por coluna (AgenteAtivacaoEsquemaTest).
        assertThat(papelTem("agente", "SELECT")).isTrue();
        assertThat(papelTem("agente", "INSERT")).isTrue();
        for (String privilegio : new String[] {"UPDATE", "DELETE", "TRUNCATE"}) {
            assertThat(papelTem("agente", privilegio)).as(privilegio).isFalse();
        }
    }

    @Test
    void agenteDeOutroTenantEhRecusado() {
        assertThatThrownBy(() -> receber(tenantB, "AGENTE", agenteA, "b".repeat(64)))
                .hasMessageContaining("foreign key");
    }

    @Test
    void canalAgenteExigeAgenteEOutroCanalNaoTemAgente() {
        assertThatThrownBy(() -> receber(tenantA, "AGENTE", null, "b".repeat(64))).hasMessageContaining("check constraint");
        assertThatThrownBy(() -> receber(tenantA, "UPLOAD", agenteA, "c".repeat(64))).hasMessageContaining("check constraint");
        assertThatThrownBy(() -> receber(tenantA, "FTP", null, "d".repeat(64))).hasMessageContaining("check constraint");
    }

    @Test
    void sha256ForaDoFormatoEhRecusado() {
        assertThatThrownBy(() -> receber(tenantA, "AGENTE", agenteA, "A".repeat(64))).hasMessageContaining("check constraint");
    }

    @Test
    void resultadoDeOutroTenantEhRecusado() {
        long id = receber(tenantA, "AGENTE", agenteA, "a".repeat(64));

        assertThatThrownBy(() -> resultado(tenantB, id, "REJEITADO", "XML_INSEGURO")).hasMessageContaining("foreign key");
    }

    @Test
    void rejeitadoExigeMotivoCodificadoSemTextoLivre() {
        long id = receber(tenantA, "AGENTE", agenteA, "a".repeat(64));

        assertThatThrownBy(() -> resultado(tenantA, id, "REJEITADO", null)).hasMessageContaining("check constraint");
        assertThatThrownBy(() -> resultado(tenantA, id, "REJEITADO", "<!DOCTYPE x>")).hasMessageContaining("check constraint");
        assertThatThrownBy(() -> resultado(tenantA, id, "RECEBIDO", null)).hasMessageContaining("check constraint");
        assertThatCode(() -> resultado(tenantA, id, "ACEITO", null)).doesNotThrowAnyException();
    }

    @Test
    void credencialDeAgenteEhUnicaEStatusValidado() {
        assertThatThrownBy(() -> novoAgente(tenantB, "1".repeat(64))).hasMessageContaining("duplicate key");
        assertThatThrownBy(() -> novoAgente(tenantA, "texto-em-claro")).hasMessageContaining("check constraint");
        assertThatThrownBy(() -> executar("insert into agente (tenant_id, nome, status) values (" + tenantA + ", 'x', 'OUTRO')"))
                .hasMessageContaining("check constraint");
    }
}
