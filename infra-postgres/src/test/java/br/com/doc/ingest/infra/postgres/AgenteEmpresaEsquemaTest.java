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
 * Restrições de {@code agente_empresa} (V27; E5-S09, DA-115, DA-109 item 2): empresas que o agente pode enviar
 * e consultar. FKs compostas com {@code tenant_id} (o banco recusa vínculo entre tenants) e append-only (inv. 6).
 */
class AgenteEmpresaEsquemaTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();

    private Jdbi jdbi;
    private long tenantA;
    private long tenantB;
    private long agenteA;
    private long agenteB;
    private long empresaA;
    private long empresaB;

    @BeforeEach
    void prepara() {
        DataSource ds = dataSourceNoSchema("agente_empresa_esquema_" + CONTADOR.incrementAndGet());
        Migracoes.aplicar(ds);
        jdbi = Jdbi.create(ds);
        tenantA = jdbi.withHandle(AgenteEmpresaEsquemaTest::novoTenant);
        tenantB = jdbi.withHandle(AgenteEmpresaEsquemaTest::novoTenant);
        agenteA = novoAgente(tenantA, "1".repeat(64));
        agenteB = novoAgente(tenantB, "2".repeat(64));
        empresaA = novaEmpresa(tenantA, "11111111000111");
        empresaB = novaEmpresa(tenantB, "22222222000122");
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

    private long novaEmpresa(long tenant, String cnpj) {
        return jdbi.withHandle(h -> h.createUpdate("insert into empresa (tenant_id, cnpj, raiz_cnpj, razao_social, tipo, ambiente) "
                        + "values (:t, :c, :r, 'Empresa', 'EMPRESA', 'HOMOLOGACAO')")
                .bind("t", tenant).bind("c", cnpj).bind("r", cnpj.substring(0, 8))
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    private void vincular(long tenant, long agente, long empresa) {
        jdbi.useHandle(h -> h.createUpdate("insert into agente_empresa (tenant_id, agente_id, empresa_id) values (:t, :a, :e)")
                .bind("t", tenant).bind("a", agente).bind("e", empresa).execute());
    }

    private void executar(String sql) {
        jdbi.useHandle(h -> h.execute(sql));
    }

    private long conta() {
        return jdbi.withHandle(h -> h.createQuery("select count(*) from agente_empresa").mapTo(Long.class).one());
    }

    private boolean papelTem(String privilegio) {
        return jdbi.withHandle(h -> h.createQuery("select has_table_privilege('fiscal_app', 'agente_empresa', :p)")
                .bind("p", privilegio).mapTo(Boolean.class).one());
    }

    @Test
    void aceitaVinculoDoMesmoTenant() {
        assertThatCode(() -> vincular(tenantA, agenteA, empresaA)).doesNotThrowAnyException();
        assertThat(conta()).isEqualTo(1);
    }

    @Test
    void agenteOuEmpresaDeOutroTenantSaoRecusados() {
        assertThatThrownBy(() -> vincular(tenantA, agenteA, empresaB)).hasMessageContaining("foreign key");
        assertThatThrownBy(() -> vincular(tenantA, agenteB, empresaA)).hasMessageContaining("foreign key");
        assertThatThrownBy(() -> vincular(tenantB, agenteA, empresaA)).hasMessageContaining("foreign key");
        assertThat(conta()).isZero();
    }

    @Test
    void vinculoRepetidoEhRecusado() {
        vincular(tenantA, agenteA, empresaA);

        assertThatThrownBy(() -> vincular(tenantA, agenteA, empresaA)).hasMessageContaining("duplicate key");
    }

    @Test
    void updateEDeleteEmAgenteEmpresaSaoRecusados() {
        vincular(tenantA, agenteA, empresaA);
        long outraEmpresa = novaEmpresa(tenantA, "33333333000133");

        assertThatThrownBy(() -> executar("update agente_empresa set empresa_id = " + outraEmpresa))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> executar("delete from agente_empresa")).hasMessageContaining("append-only");
        assertThat(conta()).isEqualTo(1);
    }

    @Test
    void papelDaAplicacaoSoLeEInsere() {
        assertThat(papelTem("SELECT")).isTrue();
        assertThat(papelTem("INSERT")).isTrue();
        for (String privilegio : new String[] {"UPDATE", "DELETE", "TRUNCATE"}) {
            assertThat(papelTem(privilegio)).as(privilegio).isFalse();
        }
    }
}
