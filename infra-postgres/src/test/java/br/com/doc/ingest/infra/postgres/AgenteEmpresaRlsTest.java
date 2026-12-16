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
 * Isolamento por tenant de {@code agente_empresa} (V27; ADR-013, §13). Semeia como superuser e verifica como
 * usuário sem superuser (superuser ignora RLS).
 */
class AgenteEmpresaRlsTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();

    private Jdbi admin;
    private Jdbi app;
    private long tenantA;
    private long tenantB;
    private long agenteB;
    private long empresaB;

    @BeforeEach
    void prepara() {
        String schema = "agente_empresa_rls_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        app = UsuarioAppCatalogo.jdbi(admin, schema);
        long[] a = semear("1", "11111111000111");
        long[] b = semear("2", "22222222000122");
        tenantA = a[0];
        tenantB = b[0];
        agenteB = b[1];
        empresaB = b[2];
    }

    /** Devolve {tenant, agente, empresa}. */
    private long[] semear(String hash, String cnpj) {
        return admin.inTransaction(h -> {
            long tenant = h.createUpdate("insert into tenant (nome) values ('t')")
                    .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
            long agente = h.createUpdate("insert into agente (tenant_id, nome, status, credencial_hash, ativado_em) "
                            + "values (:t, 'agente', 'ATIVO', :h, now())")
                    .bind("t", tenant).bind("h", hash.repeat(64))
                    .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
            long empresa = h.createUpdate("insert into empresa (tenant_id, cnpj, raiz_cnpj, razao_social, tipo, ambiente) "
                            + "values (:t, :c, :r, 'Empresa', 'EMPRESA', 'HOMOLOGACAO')")
                    .bind("t", tenant).bind("c", cnpj).bind("r", cnpj.substring(0, 8))
                    .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
            h.createUpdate("insert into agente_empresa (tenant_id, agente_id, empresa_id) values (:t, :a, :e)")
                    .bind("t", tenant).bind("a", agente).bind("e", empresa).execute();
            return new long[] {tenant, agente, empresa};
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
        return h.createQuery("select tenant_id from agente_empresa").mapTo(Long.class).list();
    }

    @Test
    void semTenantNaoVeNada() {
        assertThat(app.withHandle(AgenteEmpresaRlsTest::tenantsVistos)).isEmpty();
    }

    @Test
    void tenantANaoLeVinculoDeB() {
        assertThat(comoTenant(tenantA, AgenteEmpresaRlsTest::tenantsVistos)).containsExactly(tenantA);
        assertThat(comoTenant(tenantB, AgenteEmpresaRlsTest::tenantsVistos)).containsExactly(tenantB);
    }

    @Test
    void tenantANaoGravaVinculoEmNomeDeB() {
        assertThatThrownBy(() -> comoTenant(tenantA, h -> (Integer) h.execute(
                "insert into agente_empresa (tenant_id, agente_id, empresa_id) values ("
                        + tenantB + ", " + agenteB + ", " + empresaB + ")")))
                .hasMessageContaining("row-level security");
    }
}
