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

/** Restrições da tabela {@code consentimento} (V14, §8, DA-50, inv. 6). Roda como superuser, em schema próprio. */
class ConsentimentoEsquemaTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();

    private Jdbi jdbi;
    private long tenantA;
    private long tenantB;
    private long empresaA;

    @BeforeEach
    void prepara() {
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema("consentimento_esquema_" + CONTADOR.incrementAndGet());
        Migracoes.aplicar(ds);
        jdbi = Jdbi.create(ds);
        tenantA = jdbi.withHandle(ConsentimentoEsquemaTest::novoTenant);
        tenantB = jdbi.withHandle(ConsentimentoEsquemaTest::novoTenant);
        empresaA = jdbi.withHandle(h -> novaEmpresa(h, tenantA, "11222333000181"));
    }

    private static long novoTenant(Handle h) {
        return h.createUpdate("insert into tenant (nome) values ('t')")
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
    }

    private static long novaEmpresa(Handle h, long tenant, String cnpj) {
        return h.createUpdate("insert into empresa (tenant_id, cnpj, raiz_cnpj, razao_social, tipo, ambiente) "
                        + "values (:t, :c, :r, 'x', 'EMPRESA', 'PRODUCAO')")
                .bind("t", tenant).bind("c", cnpj).bind("r", cnpj.substring(0, 8))
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
    }

    private long conceder(long tenant, long empresa, String finalidade) {
        return jdbi.withHandle(h -> h.createUpdate("insert into consentimento (tenant_id, empresa_id, finalidade, escopo, "
                        + "concedido_por, concedido_em, evidencia_ref) values (:t, :e, :f, 'tudo', 'op', now(), 'contrato/1')")
                .bind("t", tenant).bind("e", empresa).bind("f", finalidade)
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    private void revogar(long tenant, long empresa, long concessao) {
        jdbi.useHandle(h -> h.createUpdate("insert into consentimento (tenant_id, empresa_id, finalidade, escopo, "
                        + "concedido_por, concedido_em, evidencia_ref, revoga_id, revogado_em) "
                        + "select tenant_id, :e, finalidade, escopo, 'op', concedido_em, evidencia_ref, id, now() "
                        + "from consentimento where id = :c")
                .bind("e", empresa).bind("c", concessao).execute());
        // tenant da revogação vem da própria concessão; o teste de outro tenant usa insert explícito abaixo
    }

    private void executar(String sql) {
        jdbi.useHandle(h -> h.execute(sql));
    }

    private boolean papelTem(String privilegio) {
        return jdbi.withHandle(h -> h.createQuery("select has_table_privilege('fiscal_app', 'consentimento', :p)")
                .bind("p", privilegio).mapTo(Boolean.class).one());
    }

    @Test
    void finalidadeInvalidaEhRecusada() {
        assertThatThrownBy(() -> conceder(tenantA, empresaA, "OUTRA")).hasMessageContaining("check constraint");
        for (String f : new String[] {"COLETA_DFE", "CIENCIA_AUTOMATICA", "ENTREGA_INTEGRADOR", "CREDITO"}) {
            assertThatCode(() -> conceder(tenantA, empresaA, f)).doesNotThrowAnyException();
        }
    }

    @Test
    void empresaDeOutroTenantEhRecusada() {
        assertThatThrownBy(() -> conceder(tenantB, empresaA, "COLETA_DFE")).hasMessageContaining("foreign key");
    }

    @Test
    void revogacaoDeOutroTenantEhRecusada() {
        long concessao = conceder(tenantA, empresaA, "COLETA_DFE");
        long empresaB = jdbi.withHandle(h -> novaEmpresa(h, tenantB, "11222333000181"));

        assertThatThrownBy(() -> jdbi.useHandle(h -> h.createUpdate("insert into consentimento (tenant_id, empresa_id, "
                        + "finalidade, escopo, concedido_por, concedido_em, evidencia_ref, revoga_id, revogado_em) "
                        + "values (:t, :e, 'COLETA_DFE', 'tudo', 'op', now(), 'contrato/1', :c, now())")
                .bind("t", tenantB).bind("e", empresaB).bind("c", concessao).execute()))
                .hasMessageContaining("foreign key");
    }

    @Test
    void segundaRevogacaoDaMesmaConcessaoEhRecusada() {
        long concessao = conceder(tenantA, empresaA, "COLETA_DFE");
        revogar(tenantA, empresaA, concessao);

        assertThatThrownBy(() -> revogar(tenantA, empresaA, concessao)).hasMessageContaining("duplicate key");
    }

    @Test
    void updateEDeleteSaoRecusados() {
        conceder(tenantA, empresaA, "COLETA_DFE");

        assertThatThrownBy(() -> executar("update consentimento set escopo = 'x'")).hasMessageContaining("append-only");
        assertThatThrownBy(() -> executar("delete from consentimento")).hasMessageContaining("append-only");
    }

    @Test
    void papelDaAplicacaoSoTemSelectEInsert() {
        assertThat(papelTem("SELECT")).isTrue();
        assertThat(papelTem("INSERT")).isTrue();
        assertThat(papelTem("UPDATE")).isFalse();
        assertThat(papelTem("DELETE")).isFalse();
        assertThat(papelTem("TRUNCATE")).isFalse();
    }
}
