package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.push.AutenticadorIngestao;
import br.com.doc.ingest.domain.push.CredencialAgente;
import br.com.doc.ingest.domain.push.FalhaAutenticacaoException;
import br.com.doc.ingest.domain.push.OrigemAutenticada;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.security.SecureRandom;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * {@code JdbiAutenticadorIngestao} (DA-70) contra Postgres real, como usuário sem superuser e <b>sem tenant
 * fixado</b>: a busca passa pela função {@code autenticar_agente} (V21, molde da V11), que só devolve ids.
 */
class JdbiAutenticadorIngestaoTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final SecureRandom ALEATORIO = new SecureRandom();

    private Jdbi admin;
    private Jdbi app;
    private AutenticadorIngestao autenticador;
    private long tenantA;
    private long tenantB;

    @BeforeEach
    void prepara() {
        String schema = "autenticador_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        app = UsuarioAppCatalogo.jdbi(admin, schema);
        autenticador = new JdbiAutenticadorIngestao(app);
        tenantA = novoTenant();
        tenantB = novoTenant();
    }

    private long novoTenant() {
        return admin.withHandle(h -> h.createUpdate("insert into tenant (nome) values ('t')")
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    /** Provisão por SQL (a ativação por código é da Fase 7): só o hash vai para o banco. */
    private long agente(long tenant, CredencialAgente credencial, String status, boolean revogado) {
        return admin.withHandle(h -> h.createUpdate("insert into agente (tenant_id, nome, status, credencial_hash, "
                        + "ativado_em, revogado_em, codigo_expira_em) values (:t, 'agente', :s, :h, now(), "
                        + (revogado || status.equals("REVOGADO") ? "now()" : "null")
                        + ", now() + interval '1 day')")
                .bind("t", tenant).bind("s", status).bind("h", credencial.hash())
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    @Test
    void tokenValidoDeAgenteAtivoDevolveAOrigem() {
        CredencialAgente doA = CredencialAgente.gerar(ALEATORIO);
        CredencialAgente doB = CredencialAgente.gerar(ALEATORIO);
        long agenteA = agente(tenantA, doA, "ATIVO", false);
        long agenteB = agente(tenantB, doB, "ATIVO", false);

        assertThat(autenticador.autenticar(doA.token())).contains(OrigemAutenticada.agente(tenantA, agenteA));
        assertThat(autenticador.autenticar(doB.token())).contains(OrigemAutenticada.agente(tenantB, agenteB));
    }

    @Test
    void tokenDesconhecidoDevolveVazio() {
        agente(tenantA, CredencialAgente.gerar(ALEATORIO), "ATIVO", false);

        assertThat(autenticador.autenticar(CredencialAgente.gerar(ALEATORIO).token())).isEmpty();
        assertThat(autenticador.autenticar("qualquer coisa".toCharArray())).isEmpty();
    }

    @Test
    void tokenNuloOuVazioDevolveVazio() {
        assertThat(autenticador.autenticar(null)).isEmpty();
        assertThat(autenticador.autenticar(new char[0])).isEmpty();
    }

    @Test
    void agenteRevogadoDevolveVazio() {
        CredencialAgente c = CredencialAgente.gerar(ALEATORIO);
        agente(tenantA, c, "ATIVO", true);

        assertThat(autenticador.autenticar(c.token())).isEmpty();
    }

    @Test
    void agenteComStatusDiferenteDeAtivoDevolveVazio() {
        CredencialAgente pendente = CredencialAgente.gerar(ALEATORIO);
        CredencialAgente revogado = CredencialAgente.gerar(ALEATORIO);
        agente(tenantA, pendente, "PENDENTE", false);
        agente(tenantA, revogado, "REVOGADO", false);

        assertThat(autenticador.autenticar(pendente.token())).isEmpty();
        assertThat(autenticador.autenticar(revogado.token())).isEmpty();
    }

    @Test
    void tokenNuncaEGravadoNoBanco() {
        CredencialAgente c = CredencialAgente.gerar(ALEATORIO);
        agente(tenantA, c, "ATIVO", false);
        autenticador.autenticar(c.token());

        String token = new String(c.token());
        List<Map<String, Object>> linhas = admin.withHandle(h -> h.createQuery("select * from agente").mapToMap().list());
        assertThat(linhas.toString()).doesNotContain(token).doesNotContain(token.substring(4));
        assertThat(linhas.toString()).contains(c.hash());
    }

    @Test
    void funcaoDevolveSoIdsESemTenantOPapelDaAppNaoLeAgente() {
        CredencialAgente c = CredencialAgente.gerar(ALEATORIO);
        agente(tenantA, c, "ATIVO", false);

        long visiveis = app.withHandle(h -> h.createQuery("select count(*) from agente").mapTo(Long.class).one());
        List<String> colunas = app.withHandle(h -> h.createQuery("select * from autenticar_agente(:h)")
                .bind("h", c.hash())
                .scanResultSet((rs, ctx) -> {
                    var meta = rs.get().getMetaData();
                    List<String> lista = new java.util.ArrayList<>();
                    for (int i = 1; i <= meta.getColumnCount(); i++) {
                        lista.add(meta.getColumnName(i) + ":" + meta.getColumnTypeName(i));
                    }
                    return lista;
                }));

        assertThat(visiveis).isZero();
        assertThat(colunas).containsExactly("agente_id:int8", "tenant_id:int8");
    }

    @Test
    void falhaDoBancoNaoEcoaTokenNemHash() {
        CredencialAgente c = CredencialAgente.gerar(ALEATORIO);
        PGSimpleDataSource fora = new PGSimpleDataSource();
        fora.setUrl("jdbc:postgresql://127.0.0.1:1/inexistente");
        fora.setConnectTimeout(1);
        AutenticadorIngestao semBanco = new JdbiAutenticadorIngestao(Jdbi.create((DataSource) fora));

        FalhaAutenticacaoException e = catchThrowableOfType(FalhaAutenticacaoException.class,
                () -> semBanco.autenticar(c.token()));

        StringWriter pilha = new StringWriter();
        e.printStackTrace(new PrintWriter(pilha));
        assertThat(e).hasNoCause();
        assertThat(pilha.toString()).doesNotContain(new String(c.token())).doesNotContain(c.hash());
        assertThat(semBanco.toString()).doesNotContain(new String(c.token()));
    }
}
