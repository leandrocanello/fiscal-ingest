package br.com.doc.ingest.cli;

import br.com.doc.ingest.infra.postgres.Migracoes;
import br.com.doc.ingest.infra.postgres.PostgresTestBase;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** E4-S08: `tenant` e `empresa` da CLI (RLS FORCE: a empresa grava com app.tenant_id). */
class CadastroTenantEmpresaCliTest extends PostgresTestBase {

    private static final String SCHEMA = "cli_cadastro";
    private static final String CNPJ = "11222333000181";
    private static final String CNPJ_ALFA = "12ABC34501DE35";
    private static DataSource ds;
    private static Jdbi jdbi;

    private final ByteArrayOutputStream bufSaida = new ByteArrayOutputStream();
    private final ByteArrayOutputStream bufErro = new ByteArrayOutputStream();

    @BeforeAll
    static void preparar() {
        ds = dataSourceNoSchema(SCHEMA);
        Migracoes.aplicar(ds);
        jdbi = Jdbi.create(ds);
    }

    private int tenant(String... opcoes) {
        return new ComandoTenant(ds, new PrintStream(bufSaida), new PrintStream(bufErro))
                .executar(Argumentos.interpretar("tenant", List.of(opcoes)));
    }

    private int empresa(String... opcoes) {
        return new ComandoEmpresa(ds, new PrintStream(bufSaida), new PrintStream(bufErro))
                .executar(Argumentos.interpretar("empresa", List.of(opcoes)));
    }

    private long novoTenant() {
        tenant("--nome", "Escritorio Sintetico");
        return Long.parseLong(bufSaida.toString().trim());
    }

    private String[] opcoesEmpresa(long tenant, String cnpj) {
        return new String[] {"--tenant", Long.toString(tenant), "--cnpj", cnpj, "--razao-social", "Empresa Sintetica",
                "--tipo", "EMPRESA", "--ambiente", "HOMOLOGACAO"};
    }

    private long contarEmpresas(String cnpj) {
        return jdbi.withHandle(h -> h.createQuery("select count(*) from empresa where cnpj = :c")
                .bind("c", cnpj).mapTo(Long.class).one());
    }

    @Test
    void tenantImprimeOId() {
        assertThat(tenant("--nome", "Escritorio X")).isZero();
        long id = Long.parseLong(bufSaida.toString().trim());
        String nome = jdbi.withHandle(h -> h.createQuery("select nome from tenant where id = :i")
                .bind("i", id).mapTo(String.class).one());
        assertThat(nome).isEqualTo("Escritorio X");
    }

    @Test
    void empresaGravaComRaizCalculada() {
        long tenant = novoTenant();
        bufSaida.reset();

        assertThat(empresa(opcoesEmpresa(tenant, CNPJ))).isZero();

        var raiz = jdbi.withHandle(h -> h.createQuery("select raiz_cnpj from empresa where cnpj = :c")
                .bind("c", CNPJ).mapTo(String.class).one());
        assertThat(raiz).isEqualTo("11222333");
        assertThat(bufSaida.toString().trim()).matches("\\d+");
    }

    @Test
    void cnpjAlfanumericoValidoEAceito() {
        long tenant = novoTenant();
        assertThat(empresa(opcoesEmpresa(tenant, CNPJ_ALFA))).isZero();
        assertThat(contarEmpresas(CNPJ_ALFA)).isEqualTo(1);
    }

    @Test
    void cnpjComDvInvalidoSaiComDoisSemGravar() {
        long tenant = novoTenant();
        assertThat(empresa(opcoesEmpresa(tenant, "11222333000182"))).isEqualTo(2);
        assertThat(contarEmpresas("11222333000182")).isZero();
        assertThat(bufErro.toString()).doesNotContain("11222333000182");
    }

    @Test
    void repetirAMesmaEmpresaDevolveOIdExistente() {
        long tenant = novoTenant();
        bufSaida.reset();
        empresa(opcoesEmpresa(tenant, "45723174000110"));
        String primeiro = bufSaida.toString().trim();
        bufSaida.reset();

        assertThat(empresa(opcoesEmpresa(tenant, "45723174000110"))).isZero();

        assertThat(bufSaida.toString().trim()).isEqualTo(primeiro);
        assertThat(contarEmpresas("45723174000110")).isEqualTo(1);
    }

    @Test
    void tenantInexistenteSaiComUm() {
        assertThat(empresa(opcoesEmpresa(999_999_999L, "11444777000161"))).isEqualTo(1);
        assertThat(contarEmpresas("11444777000161")).isZero();
    }
}
