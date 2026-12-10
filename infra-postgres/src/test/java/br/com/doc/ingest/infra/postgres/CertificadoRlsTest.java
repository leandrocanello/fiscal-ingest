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
 * Isolamento por tenant da {@code certificado} (ADR-013, §13, V14). Semeia como superuser e verifica com o
 * login da aplicação (superuser ignora RLS).
 */
class CertificadoRlsTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();

    private Jdbi admin;
    private Jdbi app;
    private String schema;
    private long tenantA;
    private long tenantB;
    private long empresaA;
    private long empresaB;

    @BeforeEach
    void prepara() {
        schema = "certificado_rls_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        app = UsuarioAppCatalogo.jdbi(admin, schema);
        tenantA = admin.withHandle(CertificadoRlsTest::novoTenant);
        tenantB = admin.withHandle(CertificadoRlsTest::novoTenant);
        empresaA = admin.withHandle(h -> novaEmpresa(h, tenantA));
        empresaB = admin.withHandle(h -> novaEmpresa(h, tenantB));
        admin.useHandle(h -> inserir(h, tenantA, empresaA, "a".repeat(64)));
        admin.useHandle(h -> inserir(h, tenantB, empresaB, "b".repeat(64)));
    }

    static long novoTenant(Handle h) {
        return h.createUpdate("insert into tenant (nome) values ('t')")
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
    }

    static long novaEmpresa(Handle h, long tenant) {
        return h.createUpdate("insert into empresa (tenant_id, cnpj, raiz_cnpj, razao_social, tipo, ambiente) "
                        + "values (:t, '11222333000181', '11222333', 'e', 'EMPRESA', 'HOMOLOGACAO')")
                .bind("t", tenant)
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
    }

    static int inserir(Handle h, long tenant, long titular, String fingerprint) {
        return h.createUpdate("""
                        insert into certificado (tenant_id, titular_empresa_id, cnpj, fingerprint,
                                                 pfx_cifrado_ref, pfx_cifrado_sha256, senha_cifrada_ref, senha_cifrada_sha256,
                                                 valido_de, valido_ate, enviado_em, enviado_por)
                        values (:t, :e, '12ABC34501DE35', :f, 'cofre/pfx', :s, 'cofre/senha', :s,
                                '2026-01-01T00:00:00Z', '2027-01-01T00:00:00Z', now(), 'teste')""")
                .bind("t", tenant).bind("e", titular).bind("f", fingerprint).bind("s", "c".repeat(64))
                .execute();
    }

    private <T> T comoTenant(long tenant, Function<Handle, T> acao) {
        return app.inTransaction(h -> {
            h.createQuery("select set_config('app.tenant_id', :t, true)")
                    .bind("t", Long.toString(tenant)).mapTo(String.class).one();
            return acao.apply(h);
        });
    }

    private static List<Long> tenantsVistos(Handle h) {
        return h.createQuery("select tenant_id from certificado").mapTo(Long.class).list();
    }

    private long contaComoAdmin() {
        return admin.withHandle(h -> h.createQuery("select count(*) from certificado").mapTo(Long.class).one());
    }

    @Test
    void usuarioDoTesteNaoEhSuperuser() {
        boolean privilegiado = app.withHandle(h -> h.createQuery(
                        "select rolsuper or rolbypassrls from pg_roles where rolname = current_user")
                .mapTo(Boolean.class).one());

        assertThat(privilegiado).isFalse();
    }

    @Test
    void rlsHabilitadaEForcadaAteParaODono() {
        List<Boolean> flags = admin.withHandle(h -> h.createQuery("""
                        select unnest(array[c.relrowsecurity, c.relforcerowsecurity]) from pg_class c
                        join pg_namespace n on n.oid = c.relnamespace
                        where n.nspname = :s and c.relname = 'certificado'""")
                .bind("s", schema).mapTo(Boolean.class).list());

        assertThat(flags).containsExactly(true, true);
    }

    @Test
    void semTenantNaoVeNada() {
        List<Long> semTenant = app.withHandle(CertificadoRlsTest::tenantsVistos);
        List<Long> comTenantVazio = app.inTransaction(h -> {
            h.createQuery("select set_config('app.tenant_id', '', true)").mapTo(String.class).one();
            return tenantsVistos(h);
        });

        assertThat(semTenant).isEmpty();
        assertThat(comTenantVazio).isEmpty();
    }

    @Test
    void tenantANaoVeCertificadoDeB() {
        assertThat(comoTenant(tenantA, CertificadoRlsTest::tenantsVistos)).containsExactly(tenantA);
        assertThat(comoTenant(tenantB, CertificadoRlsTest::tenantsVistos)).containsExactly(tenantB);
    }

    @Test
    void tenantAInsereOProprio() {
        int inseridas = comoTenant(tenantA, h -> inserir(h, tenantA, empresaA, "d".repeat(64)));

        assertThat(inseridas).isEqualTo(1);
        assertThat(contaComoAdmin()).isEqualTo(3);
    }

    @Test
    void insertComTenantDiferenteDoFixadoRecusado() {
        assertThatThrownBy(() -> comoTenant(tenantA, h -> inserir(h, tenantB, empresaB, "d".repeat(64))))
                .hasMessageContaining("row-level security");

        assertThat(contaComoAdmin()).isEqualTo(2);
    }
}
