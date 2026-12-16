package br.com.doc.ingest.api.ingestao;

import br.com.doc.ingest.domain.push.CredencialAgente;
import br.com.doc.ingest.infra.postgres.Migracoes;
import br.com.doc.ingest.infra.postgres.PostgresTestBase;
import br.com.doc.ingest.infra.postgres.UsuarioAppCatalogo;
import org.jdbi.v3.core.Jdbi;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;

import javax.sql.DataSource;
import java.security.SecureRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Banco dos testes de integração do app-api: um schema migrado por classe de teste no Postgres do
 * Testcontainers, e um login sem superuser que herda de {@code fiscal_app} (a RLS vale, como em produção).
 * Senha fixa, sem valor fora do container.
 */
public final class BancoIngestaoTeste {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final String LOGIN = "api_ingestao_teste";
    private static final SecureRandom ALEATORIO = new SecureRandom();

    public final String schema;
    public final Jdbi admin;
    public final Jdbi app;

    private BancoIngestaoTeste(String schema, Jdbi admin, Jdbi app) {
        this.schema = schema;
        this.admin = admin;
        this.app = app;
    }

    public static BancoIngestaoTeste novo(String prefixo) {
        String schema = prefixo + "_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = PostgresTestBase.dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        Jdbi admin = Jdbi.create(ds);
        admin.useHandle(h -> {
            h.execute("do $$ begin if not exists (select 1 from pg_roles where rolname = '" + LOGIN + "') then "
                    + "create role " + LOGIN + " login nosuperuser nobypassrls password '" + LOGIN + "' "
                    + "in role fiscal_app; end if; end $$");
            h.execute("grant usage on schema " + schema + " to " + LOGIN);
        });
        PGSimpleDataSource appDs = new PGSimpleDataSource();
        appDs.setUrl(url());
        appDs.setUser(LOGIN);
        appDs.setPassword(LOGIN);
        appDs.setCurrentSchema(schema);
        return new BancoIngestaoTeste(schema, admin, Jdbi.create((DataSource) appDs));
    }

    private static String url() {
        return ((PGSimpleDataSource) PostgresTestBase.dataSource()).getUrl();
    }

    /** Aponta o app-api para o schema, com o login da aplicação. */
    public void registrar(DynamicPropertyRegistry registro) {
        String url = url();
        registro.add("fiscal.postgres.url", () -> url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema);
        registro.add("fiscal.postgres.usuario", () -> LOGIN);
        registro.add("fiscal.postgres.senha", () -> LOGIN);
    }

    public long novoTenant() {
        return admin.withHandle(h -> h.createUpdate("insert into tenant (nome) values ('t')")
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    /** Provisão do agente por SQL (a ativação é da Fase 7); devolve o token em claro, só para o teste. */
    String novoAgenteAtivo(long tenant) {
        CredencialAgente credencial = CredencialAgente.gerar(ALEATORIO);
        admin.useHandle(h -> h.createUpdate("insert into agente (tenant_id, nome, status, credencial_hash, ativado_em) "
                        + "values (:t, 'agente', 'ATIVO', :h, now())")
                .bind("t", tenant).bind("h", credencial.hash()).execute());
        return new String(credencial.token());
    }

    int recebimentosCom(long tenant, String sha256) {
        return admin.withHandle(h -> h.createQuery(
                        "select count(*) from recebimento where tenant_id = :t and sha256 = :sha")
                .bind("t", tenant).bind("sha", sha256).mapTo(Integer.class).one());
    }

    int mensagensPushCom(long tenant, String sha256) {
        return admin.withHandle(h -> h.createQuery("select count(*) from outbox where topico = 'push.recebidos' "
                        + "and chave = :t and payload->>'sha256' = :sha")
                .bind("t", Long.toString(tenant)).bind("sha", sha256).mapTo(Integer.class).one());
    }

    String chaveDoBlob(long tenant, String sha256) {
        return admin.withHandle(h -> h.createQuery(
                        "select blob_ref from recebimento where tenant_id = :t and sha256 = :sha")
                .bind("t", tenant).bind("sha", sha256).mapTo(String.class).one());
    }
}
