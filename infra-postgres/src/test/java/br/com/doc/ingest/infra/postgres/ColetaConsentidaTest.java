package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.consentimento.Finalidade;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Função {@code coleta_consentida} (V15; D1 (a) e D2 (a) da E4-S03): a coleta não tem tenant, mas o consentimento
 * tem. Sempre como {@code fiscal_app} (sem superuser), com RLS em {@code empresa} e {@code consentimento}.
 */
class ColetaConsentidaTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final Instant AGORA = Instant.parse("2026-11-10T12:00:00Z");
    private static final Cnpj CNPJ = new Cnpj("11222333000181");
    private static final ChaveColeta CHAVE = new ChaveColeta(new FonteId("NFE_AN"), CNPJ, Ambiente.PRODUCAO);

    private Jdbi admin;
    private Jdbi app;
    private RelogioManual relogio;
    private JdbiConsentimentos consentimentos;
    private JdbiConsentimentoColeta coleta;
    private long tenantA;
    private long tenantB;

    @BeforeEach
    void prepara() {
        String schema = "coleta_consentida_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        UsuarioAppCatalogo.ligarRlsDeEmpresa(admin, schema);
        app = UsuarioAppCatalogo.jdbi(admin, schema);
        relogio = new RelogioManual(AGORA);
        consentimentos = new JdbiConsentimentos(app, relogio);
        coleta = new JdbiConsentimentoColeta(app, relogio);
        tenantA = novoTenant();
        tenantB = novoTenant();
    }

    private long novoTenant() {
        return admin.withHandle(h -> h.createUpdate("insert into tenant (nome) values ('t')")
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    private long empresa(long tenant, Cnpj cnpj, String ambiente, boolean ativo, String tipo) {
        return admin.withHandle(h -> h.createUpdate("insert into empresa (tenant_id, cnpj, raiz_cnpj, razao_social, tipo, ambiente, ativo) "
                        + "values (:t, :c, :r, 'Empresa Sintetica', :tipo, :a, :ativo)")
                .bind("t", tenant).bind("c", cnpj.valor()).bind("r", cnpj.valor().substring(0, 8))
                .bind("a", ambiente).bind("ativo", ativo).bind("tipo", tipo)
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    private long consentir(long tenant, long empresa) {
        return consentimentos.conceder(tenant, empresa, Finalidade.COLETA_DFE, "tudo", "op", null, "contrato/1");
    }

    @Test
    void consentidaComUmTenantVigente() {
        long e = empresa(tenantA, CNPJ, "PRODUCAO", true, "EMPRESA");
        consentir(tenantA, e);

        assertThat(coleta.consentida(CHAVE)).isTrue();
    }

    @Test
    void naoConsentidaSemEmpresaAtiva() {
        long e = empresa(tenantA, CNPJ, "PRODUCAO", false, "EMPRESA");
        consentir(tenantA, e);

        assertThat(coleta.consentida(CHAVE)).isFalse();
    }

    @Test
    void ignoraOutroAmbiente() {
        long e = empresa(tenantA, CNPJ, "HOMOLOGACAO", true, "EMPRESA");
        consentir(tenantA, e);

        assertThat(coleta.consentida(CHAVE)).isFalse();
    }

    @Test
    void ignoraTenantInativo() {
        long e = empresa(tenantA, CNPJ, "PRODUCAO", true, "EMPRESA");
        consentir(tenantA, e);
        admin.useHandle(h -> h.createUpdate("update tenant set ativo = false where id = :t").bind("t", tenantA).execute());

        assertThat(coleta.consentida(CHAVE)).isFalse();
    }

    @Test
    void cnpjEmDoisTenantsConformeD1() {
        long ea = empresa(tenantA, CNPJ, "PRODUCAO", true, "EMPRESA");
        long eb = empresa(tenantB, CNPJ, "PRODUCAO", true, "EMPRESA");
        long ca = consentir(tenantA, ea);
        long cb = consentir(tenantB, eb);

        consentimentos.revogar(tenantA, ca, "op");
        assertThat(coleta.consentida(CHAVE)).as("basta um tenant com consentimento").isTrue();

        consentimentos.revogar(tenantB, cb, "op");
        assertThat(coleta.consentida(CHAVE)).as("nenhum vigente").isFalse();
    }

    @Test
    void escritorioConformeD2() {
        long e = empresa(tenantA, CNPJ, "PRODUCAO", true, "ESCRITORIO");
        assertThat(coleta.consentida(CHAVE)).as("sem COLETA_DFE nem o escritório coleta").isFalse();

        consentir(tenantA, e);

        assertThat(coleta.consentida(CHAVE)).isTrue();
    }

    @Test
    void outraFinalidadeEVencimentoNaoContam() {
        long e = empresa(tenantA, CNPJ, "PRODUCAO", true, "EMPRESA");
        consentimentos.conceder(tenantA, e, Finalidade.CIENCIA_AUTOMATICA, "tudo", "op", null, "contrato/1");
        assertThat(coleta.consentida(CHAVE)).isFalse();

        consentimentos.conceder(tenantA, e, Finalidade.COLETA_DFE, "tudo", "op", AGORA.plus(Duration.ofHours(1)), "contrato/2");
        assertThat(coleta.consentida(CHAVE)).isTrue();
        relogio.avancar(Duration.ofHours(1));
        assertThat(coleta.consentida(CHAVE)).isFalse();
    }

    @Test
    void devolveSoBooleano() {
        long e = empresa(tenantA, CNPJ, "PRODUCAO", true, "EMPRESA");
        consentir(tenantA, e);

        List<String> colunas = app.withHandle(h -> h.createQuery("select * from coleta_consentida(:c, 'PRODUCAO', :agora)")
                .bind("c", CNPJ.valor()).bind("agora", java.sql.Timestamp.from(AGORA))
                .scanResultSet((rs, ctx) -> {
                    var meta = rs.get().getMetaData();
                    List<String> lista = new java.util.ArrayList<>();
                    for (int i = 1; i <= meta.getColumnCount(); i++) {
                        lista.add(meta.getColumnTypeName(i));
                    }
                    return lista;
                }));

        assertThat(colunas).containsExactly("bool");
    }

    @Test
    void semTenantFiscalAppNaoLeConsentimento() {
        long e = empresa(tenantA, CNPJ, "PRODUCAO", true, "EMPRESA");
        consentir(tenantA, e);

        long visiveis = app.withHandle(h -> h.createQuery("select count(*) from consentimento").mapTo(Long.class).one());

        assertThat(visiveis).isZero();
        assertThat(coleta.consentida(CHAVE)).isTrue();
    }
}
