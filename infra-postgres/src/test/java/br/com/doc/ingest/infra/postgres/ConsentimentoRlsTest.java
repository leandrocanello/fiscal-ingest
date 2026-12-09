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

/** Isolamento por tenant do {@code consentimento} (ADR-013, §13), verificado como {@code fiscal_app}. */
class ConsentimentoRlsTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();

    private Jdbi admin;
    private Jdbi app;
    private long tenantA;
    private long tenantB;
    private long empresaB;

    @BeforeEach
    void prepara() {
        String schema = "consentimento_rls_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        app = UsuarioAppCatalogo.jdbi(admin, schema);
        tenantA = semear();
        long[] b = semearComEmpresa();
        tenantB = b[0];
        empresaB = b[1];
    }

    private long semear() {
        return semearComEmpresa()[0];
    }

    private long[] semearComEmpresa() {
        return admin.inTransaction(h -> {
            long tenant = h.createUpdate("insert into tenant (nome) values ('t')")
                    .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
            long empresa = h.createUpdate("insert into empresa (tenant_id, cnpj, raiz_cnpj, razao_social, tipo, ambiente) "
                            + "values (:t, '11222333000181', '11222333', 'x', 'EMPRESA', 'PRODUCAO')")
                    .bind("t", tenant).executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
            h.createUpdate("insert into consentimento (tenant_id, empresa_id, finalidade, escopo, concedido_por, "
                            + "concedido_em, evidencia_ref) values (:t, :e, 'COLETA_DFE', 'tudo', 'op', now(), 'contrato/1')")
                    .bind("t", tenant).bind("e", empresa).execute();
            return new long[] {tenant, empresa};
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
        return h.createQuery("select tenant_id from consentimento").mapTo(Long.class).list();
    }

    @Test
    void semTenantNaoVeNada() {
        List<Long> semTenant = app.withHandle(ConsentimentoRlsTest::tenantsVistos);
        List<Long> comTenantVazio = app.inTransaction(h -> {
            h.createQuery("select set_config('app.tenant_id', '', true)").mapTo(String.class).one();
            return tenantsVistos(h);
        });

        assertThat(semTenant).isEmpty();
        assertThat(comTenantVazio).isEmpty();
    }

    @Test
    void tenantANaoVeNemRevogaConsentimentoDeB() {
        assertThat(comoTenant(tenantA, ConsentimentoRlsTest::tenantsVistos)).containsExactly(tenantA);

        // A tenta inserir uma concessão em nome de B: a política (with check) recusa.
        assertThatThrownBy(() -> comoTenant(tenantA, h -> h.createUpdate("insert into consentimento (tenant_id, "
                        + "empresa_id, finalidade, escopo, concedido_por, concedido_em, evidencia_ref) "
                        + "values (:b, :e, 'COLETA_DFE', 'tudo', 'op', now(), 'contrato/1')")
                .bind("b", tenantB).bind("e", empresaB).execute()))
                .hasMessageContaining("row-level security");
        // E não alcança as linhas de B para nada.
        long visiveis = comoTenant(tenantA, h -> h.createQuery("select count(*) from consentimento where tenant_id = :b")
                .bind("b", tenantB).mapTo(Long.class).one());
        assertThat(visiveis).isZero();
    }
}
