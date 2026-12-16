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
 * Isolamento por tenant do {@code feed} (ADR-013, §13) e privilégios do papel da aplicação no feed e no contador
 * (DA-78). Semeia como superuser e verifica com o login da aplicação (superuser ignora RLS).
 */
class FeedRlsTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();

    private Jdbi admin;
    private Jdbi app;
    private long tenantA;
    private long tenantB;
    private long empresaA;
    private long documentoA;

    @BeforeEach
    void prepara() {
        String schema = "feed_rls_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        app = UsuarioAppCatalogo.jdbi(admin, schema);
        tenantA = admin.withHandle(CertificadoRlsTest::novoTenant);
        tenantB = admin.withHandle(CertificadoRlsTest::novoTenant);
        empresaA = admin.withHandle(h -> CertificadoRlsTest.novaEmpresa(h, tenantA));
        long empresaB = admin.withHandle(h -> CertificadoRlsTest.novaEmpresa(h, tenantB));
        documentoA = admin.withHandle(h -> FeedEsquemaTest.novoDocumento(h, tenantA));
        long documentoB = admin.withHandle(h -> FeedEsquemaTest.novoDocumento(h, tenantB));
        admin.useHandle(h -> FeedEsquemaTest.inserirItem(h, 1, tenantA, empresaA, documentoA, "RECEBIDO", "o:1"));
        admin.useHandle(h -> FeedEsquemaTest.inserirItem(h, 2, tenantB, empresaB, documentoB, "RECEBIDO", "o:2"));
    }

    private <T> T comoTenant(long tenant, Function<Handle, T> acao) {
        return app.inTransaction(h -> {
            h.createQuery("select set_config('app.tenant_id', :t, true)")
                    .bind("t", Long.toString(tenant)).mapTo(String.class).one();
            return acao.apply(h);
        });
    }

    private static List<Long> tenantsVistos(Handle h) {
        return h.createQuery("select tenant_id from feed").mapTo(Long.class).list();
    }

    private boolean papelTem(String tabela, String privilegio) {
        return admin.withHandle(h -> h.createQuery("select has_table_privilege('fiscal_app', :tabela, :privilegio)")
                .bind("tabela", tabela).bind("privilegio", privilegio).mapTo(Boolean.class).one());
    }

    @Test
    void usuarioDoTesteNaoEhSuperuser() {
        boolean privilegiado = app.withHandle(h -> h.createQuery(
                        "select rolsuper or rolbypassrls from pg_roles where rolname = current_user")
                .mapTo(Boolean.class).one());

        assertThat(privilegiado).isFalse();
    }

    @Test
    void semTenantNaoVeNada() {
        List<Long> semTenant = app.withHandle(FeedRlsTest::tenantsVistos);
        List<Long> comTenantVazio = app.inTransaction(h -> {
            h.createQuery("select set_config('app.tenant_id', '', true)").mapTo(String.class).one();
            return tenantsVistos(h);
        });

        assertThat(semTenant).isEmpty();
        assertThat(comTenantVazio).isEmpty();
    }

    @Test
    void tenantANaoLeFeedDeB() {
        assertThat(comoTenant(tenantA, FeedRlsTest::tenantsVistos)).containsExactly(tenantA);
        assertThat(comoTenant(tenantB, FeedRlsTest::tenantsVistos)).containsExactly(tenantB);
    }

    @Test
    void tenantANaoInsereItemDeB() {
        assertThatThrownBy(() -> comoTenant(tenantA,
                h -> FeedEsquemaTest.inserirItem(h, 3, tenantB, empresaA, documentoA, "RECEBIDO", "o:3")))
                .hasMessageContaining("row-level security");
    }

    @Test
    void papelAppSemUpdateDeleteNoFeed() {
        assertThat(papelTem("feed", "SELECT")).isTrue();
        assertThat(papelTem("feed", "INSERT")).isTrue();
        for (String privilegio : List.of("UPDATE", "DELETE", "TRUNCATE")) {
            assertThat(papelTem("feed", privilegio)).as("feed " + privilegio).isFalse();
        }
        assertThat(papelTem("feed_sequencia", "SELECT")).isTrue();
        assertThat(papelTem("feed_sequencia", "UPDATE")).isTrue();
        for (String privilegio : List.of("INSERT", "DELETE", "TRUNCATE")) {
            assertThat(papelTem("feed_sequencia", privilegio)).as("feed_sequencia " + privilegio).isFalse();
        }

        assertThatThrownBy(() -> comoTenant(tenantA, h -> h.execute("update feed set tipo_mudanca = 'ATUALIZADO'")))
                .hasMessageContaining("permission denied");
        assertThatThrownBy(() -> comoTenant(tenantA, h -> h.execute("delete from feed")))
                .hasMessageContaining("permission denied");
        long ultimo = comoTenant(tenantA, h -> h.createQuery(
                "update feed_sequencia set ultimo = ultimo + 1 where id = 1 returning ultimo").mapTo(Long.class).one());
        assertThat(ultimo).isEqualTo(1);
    }
}
