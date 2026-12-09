package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.consentimento.FalhaConsentimentoException;
import br.com.doc.ingest.domain.consentimento.Finalidade;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/** {@code JdbiConsentimentos} contra Postgres real, como {@code fiscal_app} (a RLS vale). */
class JdbiConsentimentosTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final Instant AGORA = Instant.parse("2026-11-10T12:00:00Z");

    private Jdbi admin;
    private RelogioManual relogio;
    private JdbiConsentimentos consentimentos;
    private long tenantA;
    private long tenantB;
    private long empresaA;

    @BeforeEach
    void prepara() {
        String schema = "jdbi_consentimentos_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        relogio = new RelogioManual(AGORA);
        consentimentos = new JdbiConsentimentos(UsuarioAppCatalogo.jdbi(admin, schema), relogio);
        tenantA = admin.withHandle(JdbiConsentimentosTest::novoTenant);
        tenantB = admin.withHandle(JdbiConsentimentosTest::novoTenant);
        empresaA = admin.withHandle(h -> h.createUpdate("insert into empresa (tenant_id, cnpj, raiz_cnpj, razao_social, tipo, ambiente) "
                        + "values (:t, '11222333000181', '11222333', 'x', 'EMPRESA', 'PRODUCAO')")
                .bind("t", tenantA).executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    private static long novoTenant(Handle h) {
        return h.createUpdate("insert into tenant (nome) values ('t')")
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
    }

    private long conceder(Finalidade f, Instant validoAte) {
        return consentimentos.conceder(tenantA, empresaA, f, "tudo", "op", validoAte, "contrato/1");
    }

    private long contar() {
        return admin.withHandle(h -> h.createQuery("select count(*) from consentimento").mapTo(Long.class).one());
    }

    @Test
    void concederDevolveId() {
        long id = conceder(Finalidade.COLETA_DFE, null);

        assertThat(id).isPositive();
        Instant gravado = admin.withHandle(h -> h.createQuery("select concedido_em from consentimento where id = :i")
                .bind("i", id).map((rs, ctx) -> rs.getTimestamp(1).toInstant()).one());
        assertThat(gravado).isEqualTo(AGORA);
    }

    @Test
    void vigenteRespeitaOClock() {
        conceder(Finalidade.COLETA_DFE, AGORA.plus(Duration.ofHours(1)));

        assertThat(consentimentos.vigente(tenantA, empresaA, Finalidade.COLETA_DFE)).isTrue();
        relogio.avancar(Duration.ofHours(1));
        assertThat(consentimentos.vigente(tenantA, empresaA, Finalidade.COLETA_DFE)).isFalse();
    }

    @Test
    void revogarTornaNaoVigente() {
        long id = conceder(Finalidade.COLETA_DFE, null);

        assertThat(consentimentos.revogar(tenantA, id, "dono")).isTrue();

        assertThat(consentimentos.vigente(tenantA, empresaA, Finalidade.COLETA_DFE)).isFalse();
    }

    @Test
    void revogarDuasVezesEhIdempotente() {
        long id = conceder(Finalidade.COLETA_DFE, null);
        consentimentos.revogar(tenantA, id, "dono");
        long linhas = contar();

        assertThat(consentimentos.revogar(tenantA, id, "dono")).isFalse();

        assertThat(contar()).isEqualTo(linhas);
    }

    @Test
    void revogarConcessaoDeOutroTenantFalhaSemEfeito() {
        long id = conceder(Finalidade.COLETA_DFE, null);
        long linhas = contar();

        assertThatThrownBy(() -> consentimentos.revogar(tenantB, id, "intruso"))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(contar()).isEqualTo(linhas);
        assertThat(consentimentos.vigente(tenantA, empresaA, Finalidade.COLETA_DFE)).isTrue();
    }

    @Test
    void vigenteSoDaFinalidadePedida() {
        conceder(Finalidade.COLETA_DFE, null);

        assertThat(consentimentos.vigente(tenantA, empresaA, Finalidade.CIENCIA_AUTOMATICA)).isFalse();
        assertThat(consentimentos.vigente(tenantB, empresaA, Finalidade.COLETA_DFE)).isFalse();
    }

    @Test
    void falhaNaoExpoeParametros() {
        admin.useHandle(h -> h.execute("alter table consentimento add constraint recusa_escopo check (escopo <> 'segredo-escopo')"));

        var falha = catchThrowableOfType(FalhaConsentimentoException.class,
                () -> consentimentos.conceder(tenantA, empresaA, Finalidade.COLETA_DFE, "segredo-escopo", "op", null, "contrato/1"));

        assertThat(falha.codigo()).isEqualTo("23514");
        assertThat(falha.getCause()).isNull();
        assertThat(falha.getSuppressed()).isEmpty();
        var saida = new StringWriter();
        falha.printStackTrace(new PrintWriter(saida));
        assertThat(saida.toString()).doesNotContain("Failing row", "segredo-escopo", "contrato/1");
    }
}
