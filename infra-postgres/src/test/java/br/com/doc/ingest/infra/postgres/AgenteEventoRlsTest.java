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
 * Isolamento por tenant da trilha {@code agente_evento} (V28; ADR-013, §13, §14 "Trilha"). Semeia como superuser e
 * verifica como usuário sem superuser (superuser ignora RLS).
 */
class AgenteEventoRlsTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();

    private Jdbi admin;
    private Jdbi app;
    private long tenantA;
    private long tenantB;
    private long agenteB;

    @BeforeEach
    void prepara() {
        String schema = "agente_evento_rls_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        app = UsuarioAppCatalogo.jdbi(admin, schema);
        long[] a = semear("1");
        long[] b = semear("2");
        tenantA = a[0];
        tenantB = b[0];
        agenteB = b[1];
    }

    /** Devolve {tenant, agente}. */
    private long[] semear(String hash) {
        return admin.inTransaction(h -> {
            long tenant = h.createUpdate("insert into tenant (nome) values ('t')")
                    .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
            long agente = h.createUpdate("insert into agente (tenant_id, nome, status, codigo_ativacao_hash, "
                            + "codigo_expira_em) values (:t, 'agente', 'PENDENTE', :h, now() + interval '1 day')")
                    .bind("t", tenant).bind("h", hash.repeat(64))
                    .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
            h.createUpdate("insert into agente_evento (tenant_id, agente_id, tipo, ator, ocorrido_em) "
                            + "values (:t, :a, 'CODIGO_EMITIDO', 'OPERADOR', now())")
                    .bind("t", tenant).bind("a", agente).execute();
            return new long[] {tenant, agente};
        });
    }

    private <T> T comoTenant(long tenant, Function<Handle, T> acao) {
        return app.inTransaction(h -> {
            h.createQuery("select set_config('app.tenant_id', :t, true)")
                    .bind("t", Long.toString(tenant)).mapTo(String.class).one();
            return acao.apply(h);
        });
    }

    private static List<Long> tenantsVistos(Handle h) {
        return h.createQuery("select tenant_id from agente_evento").mapTo(Long.class).list();
    }

    @Test
    void semTenantNaoVeNada() {
        assertThat(app.withHandle(AgenteEventoRlsTest::tenantsVistos)).isEmpty();
    }

    @Test
    void tenantANaoLeTrilhaDeB() {
        assertThat(comoTenant(tenantA, AgenteEventoRlsTest::tenantsVistos)).containsExactly(tenantA);
        assertThat(comoTenant(tenantB, AgenteEventoRlsTest::tenantsVistos)).containsExactly(tenantB);
    }

    @Test
    void tenantANaoGravaEventoEmNomeDeB() {
        assertThatThrownBy(() -> comoTenant(tenantA, h -> (Integer) h.execute(
                "insert into agente_evento (tenant_id, agente_id, tipo, ator, ocorrido_em) values ("
                        + tenantB + ", " + agenteB + ", 'REVOGADO', 'OPERADOR', now())")))
                .hasMessageContaining("row-level security");
    }

    @Test
    void aplicacaoInsereAgentePendenteSoNoProprioTenant() {
        Long id = comoTenant(tenantA, h -> h.createUpdate("insert into agente (tenant_id, nome, status, "
                        + "codigo_ativacao_hash, codigo_expira_em) values (:t, 'novo', 'PENDENTE', :h, now() + interval '1 day')")
                .bind("t", tenantA).bind("h", "3".repeat(64))
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
        assertThat(id).isPositive();

        assertThatThrownBy(() -> comoTenant(tenantA, h -> h.createUpdate("insert into agente (tenant_id, nome, status, "
                        + "codigo_ativacao_hash, codigo_expira_em) values (:t, 'novo', 'PENDENTE', :h, now() + interval '1 day')")
                .bind("t", tenantB).bind("h", "4".repeat(64)).execute()))
                .hasMessageContaining("row-level security");
    }
}
