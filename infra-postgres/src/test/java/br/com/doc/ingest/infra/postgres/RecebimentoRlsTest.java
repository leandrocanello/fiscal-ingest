package br.com.doc.ingest.infra.postgres;

import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Isolamento por tenant de {@code agente}, {@code recebimento} e {@code recebimento_resultado} (ADR-013, §13).
 * Semeia como superuser e verifica como usuário sem superuser (superuser ignora RLS).
 */
class RecebimentoRlsTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final List<String> TABELAS = List.of("agente", "recebimento", "recebimento_resultado");

    private Jdbi admin;
    private Jdbi app;
    private long tenantA;
    private long tenantB;

    @BeforeEach
    void prepara() {
        String schema = "recebimento_rls_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        app = UsuarioAppCatalogo.jdbi(admin, schema);
        tenantA = semear("a");
        tenantB = semear("b");
    }

    private long semear(String sha) {
        return admin.inTransaction(h -> {
            long tenant = h.createUpdate("insert into tenant (nome) values ('t')")
                    .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
            long agente = h.createUpdate("insert into agente (tenant_id, nome, status, credencial_hash, ativado_em) "
                            + "values (:t, 'agente', 'ATIVO', :h, now())")
                    .bind("t", tenant).bind("h", sha.repeat(64))
                    .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
            long recebimento = h.createUpdate("insert into recebimento "
                            + "(tenant_id, canal, agente_id, sha256, blob_ref, tamanho, recebido_em) "
                            + "values (:t, 'AGENTE', :a, :s, 'raw/push/x.bin', 1, now())")
                    .bind("t", tenant).bind("a", agente).bind("s", sha.repeat(64))
                    .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
            h.createUpdate("insert into recebimento_resultado (tenant_id, recebimento_id, status, motivo, ocorrido_em) "
                            + "values (:t, :r, 'REJEITADO', 'XML_INSEGURO', now())")
                    .bind("t", tenant).bind("r", recebimento).execute();
            return tenant;
        });
    }

    private <T> T comoTenant(long tenant, Function<Handle, T> acao) {
        return app.inTransaction(h -> {
            h.createQuery("select set_config('app.tenant_id', :t, true)")
                    .bind("t", Long.toString(tenant)).mapTo(String.class).one();
            return acao.apply(h);
        });
    }

    private static List<Long> tenantsVistos(Handle h, String tabela) {
        return h.createQuery("select tenant_id from " + tabela).mapTo(Long.class).list();
    }

    @Test
    void semTenantNaoVeNada() {
        for (String tabela : TABELAS) {
            List<Long> vistos = app.withHandle(h -> tenantsVistos(h, tabela));
            assertThat(vistos).as(tabela).isEmpty();
        }
    }

    @Test
    void tenantANaoLeRecebimentoDeB() {
        for (String tabela : TABELAS) {
            List<Long> vistosPorA = comoTenant(tenantA, h -> tenantsVistos(h, tabela));
            List<Long> vistosPorB = comoTenant(tenantB, h -> tenantsVistos(h, tabela));
            assertThat(vistosPorA).as(tabela).containsExactly(tenantA);
            assertThat(vistosPorB).as(tabela).containsExactly(tenantB);
        }
    }

    @Test
    void tenantANaoGravaRecebimentoEmNomeDeB() {
        assertThatThrownBy(() -> comoTenant(tenantA, h -> (Integer) h.execute("insert into recebimento "
                + "(tenant_id, canal, sha256, blob_ref, tamanho, recebido_em) "
                + "values (" + tenantB + ", 'UPLOAD', '" + "c".repeat(64) + "', 'raw/push/y.bin', 1, now())")))
                .hasMessageContaining("row-level security");
    }
}
