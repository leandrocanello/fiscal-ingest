package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.push.AgentePendente;
import br.com.doc.ingest.domain.push.AtorAgente;
import br.com.doc.ingest.domain.push.EmpresasDoAgente;
import br.com.doc.ingest.domain.push.FalhaAtivacaoException;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * {@code JdbiEmpresasDoAgente} (E5-S09, inv. 9): o agente só enxerga as empresas vinculadas a ele em
 * {@code agente_empresa}, ativas, e só no próprio tenant (RLS).
 */
class JdbiEmpresasDoAgenteTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final Instant AGORA = Instant.parse("2026-12-16T12:00:00Z");
    private static final Cnpj CNPJ_A1 = new Cnpj("11222333000181");
    private static final Cnpj CNPJ_A2 = new Cnpj("44555666000181");
    private static final Cnpj CNPJ_B = new Cnpj("11444777000161");

    private Jdbi admin;
    private EmpresasDoAgente empresas;
    private long tenantA;
    private long tenantB;
    private long empresaA1;
    private long agenteA;
    private long agenteB;

    @BeforeEach
    void prepara() {
        String schema = "empresas_agente_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        Jdbi app = UsuarioAppCatalogo.jdbi(admin, schema);
        empresas = new JdbiEmpresasDoAgente(app);
        JdbiAtivacoesAgente ativacoes = new JdbiAtivacoesAgente(app, Clock.fixed(AGORA, ZoneOffset.UTC));
        tenantA = novoTenant();
        tenantB = novoTenant();
        empresaA1 = novaEmpresa(tenantA, CNPJ_A1);
        novaEmpresa(tenantA, CNPJ_A2);
        long empresaB = novaEmpresa(tenantB, CNPJ_B);
        agenteA = ativacoes.emitir(pendente(tenantA, empresaA1, "a".repeat(64)));
        agenteB = ativacoes.emitir(pendente(tenantB, empresaB, "b".repeat(64)));
    }

    private long novoTenant() {
        return admin.withHandle(h -> h.createUpdate("insert into tenant (nome) values ('t')")
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    private long novaEmpresa(long tenant, Cnpj cnpj) {
        return admin.withHandle(h -> h.createUpdate("insert into empresa (tenant_id, cnpj, raiz_cnpj, razao_social, tipo, ambiente) "
                        + "values (:t, :c, :r, 'Empresa', 'EMPRESA', 'HOMOLOGACAO')")
                .bind("t", tenant).bind("c", cnpj.valor()).bind("r", cnpj.valor().substring(0, 8))
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    private static AgentePendente pendente(long tenant, long empresa, String codigoHash) {
        return new AgentePendente(tenant, "agente", Set.of(empresa), codigoHash,
                AGORA.plus(Duration.ofHours(24)), AtorAgente.OPERADOR);
    }

    @Test
    void devolveAEmpresaQuandoHaVinculoEElaEstaAtiva() {
        assertThat(empresas.empresaDoAgente(tenantA, agenteA, CNPJ_A1)).contains(empresaA1);
    }

    @Test
    void empresaDoTenantSemVinculoComOAgenteDaVazio() {
        assertThat(empresas.empresaDoAgente(tenantA, agenteA, CNPJ_A2)).isEmpty();
    }

    @Test
    void cnpjInexistenteDaVazio() {
        assertThat(empresas.empresaDoAgente(tenantA, agenteA, new Cnpj("11111111000191"))).isEmpty();
    }

    @Test
    void empresaInativaDaVazio() {
        admin.useHandle(h -> h.createUpdate("update empresa set ativo = false where id = :id")
                .bind("id", empresaA1).execute());

        assertThat(empresas.empresaDoAgente(tenantA, agenteA, CNPJ_A1)).isEmpty();
    }

    @Test
    void outroTenantNaoEnxergaOVinculo() {
        assertThat(empresas.empresaDoAgente(tenantB, agenteA, CNPJ_A1)).isEmpty();
        assertThat(empresas.empresaDoAgente(tenantA, agenteB, CNPJ_B)).isEmpty();
    }

    @Test
    void bancoForaFalhaSemCausa() {
        PGSimpleDataSource fora = new PGSimpleDataSource();
        fora.setUrl("jdbc:postgresql://127.0.0.1:1/inexistente");
        fora.setConnectTimeout(1);
        EmpresasDoAgente semBanco = new JdbiEmpresasDoAgente(Jdbi.create((DataSource) fora));

        FalhaAtivacaoException e = catchThrowableOfType(FalhaAtivacaoException.class,
                () -> semBanco.empresaDoAgente(tenantA, agenteA, CNPJ_A1));

        assertThat(e).isNotNull().hasNoCause();
        StringWriter pilha = new StringWriter();
        e.printStackTrace(new PrintWriter(pilha));
        assertThat(pilha.toString()).doesNotContain(CNPJ_A1.valor());
    }
}
