package br.com.doc.ingest.infra.postgres;

import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Restrições da tabela {@code certificado} (V14, §7.4, §8, inv. 7 e 13). Roda como superuser, em schema próprio. */
class CertificadoEsquemaTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final String CNPJ_ALFANUMERICO = "12ABC34501DE35";
    private static final String HEX = "a".repeat(64);

    private Jdbi jdbi;
    private String schema;
    private long tenantA;
    private long tenantB;
    private long empresaA;
    private long empresaB;

    @BeforeEach
    void prepara() {
        schema = "certificado_esquema_" + CONTADOR.incrementAndGet();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        jdbi = Jdbi.create(ds);
        tenantA = jdbi.withHandle(CertificadoEsquemaTest::novoTenant);
        tenantB = jdbi.withHandle(CertificadoEsquemaTest::novoTenant);
        empresaA = jdbi.withHandle(h -> novaEmpresa(h, tenantA));
        empresaB = jdbi.withHandle(h -> novaEmpresa(h, tenantB));
    }

    private static long novoTenant(Handle h) {
        return h.createUpdate("insert into tenant (nome) values ('t')")
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
    }

    private static long novaEmpresa(Handle h, long tenant) {
        return h.createUpdate("insert into empresa (tenant_id, cnpj, raiz_cnpj, razao_social, tipo, ambiente) "
                        + "values (:t, '11222333000181', '11222333', 'e', 'EMPRESA', 'HOMOLOGACAO')")
                .bind("t", tenant)
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
    }

    private void inserir(long tenant, long titular, String cnpj, String fingerprint, String shaPfx, String shaSenha,
                         String validoDe, String validoAte) {
        jdbi.useHandle(h -> h.createUpdate("""
                        insert into certificado (tenant_id, titular_empresa_id, cnpj, fingerprint,
                                                 pfx_cifrado_ref, pfx_cifrado_sha256, senha_cifrada_ref, senha_cifrada_sha256,
                                                 valido_de, valido_ate, enviado_em, enviado_por)
                        values (:t, :e, :c, :f, 'cofre/pfx', :sp, 'cofre/senha', :ss,
                                cast(:de as timestamptz), cast(:ate as timestamptz), now(), 'teste')""")
                .bind("t", tenant).bind("e", titular).bind("c", cnpj).bind("f", fingerprint)
                .bind("sp", shaPfx).bind("ss", shaSenha).bind("de", validoDe).bind("ate", validoAte)
                .execute());
    }

    private void inserir(long tenant, long titular, String fingerprint) {
        inserir(tenant, titular, CNPJ_ALFANUMERICO, fingerprint, HEX, HEX, "2026-01-01T00:00:00Z", "2027-01-01T00:00:00Z");
    }

    @Test
    void criaATabelaCertificado() {
        List<String> tabelas = jdbi.withHandle(h -> h.createQuery(
                        "select table_name from information_schema.tables where table_schema = :s and table_name = 'certificado'")
                .bind("s", schema).mapTo(String.class).list());

        assertThat(tabelas).containsExactly("certificado");
    }

    @Test
    void semColunaDePfxNemSenha() {
        List<String> colunas = jdbi.withHandle(h -> h.createQuery(
                        "select column_name from information_schema.columns "
                                + "where table_schema = :s and table_name = 'certificado'")
                .bind("s", schema).mapTo(String.class).list());
        List<String> binarias = jdbi.withHandle(h -> h.createQuery(
                        "select column_name from information_schema.columns "
                                + "where table_schema = :s and table_name = 'certificado' and data_type = 'bytea'")
                .bind("s", schema).mapTo(String.class).list());

        assertThat(colunas).containsExactlyInAnyOrder("id", "tenant_id", "titular_empresa_id", "cnpj", "fingerprint",
                "pfx_cifrado_ref", "pfx_cifrado_sha256", "senha_cifrada_ref", "senha_cifrada_sha256",
                "valido_de", "valido_ate", "enviado_em", "enviado_por");
        assertThat(binarias).isEmpty();
    }

    @Test
    void uniqueTenantTitularFingerprint() {
        inserir(tenantA, empresaA, HEX);

        assertThatThrownBy(() -> inserir(tenantA, empresaA, HEX)).hasMessageContaining("duplicate key");
        assertThatCode(() -> inserir(tenantA, empresaA, "b".repeat(64))).doesNotThrowAnyException();
        assertThatCode(() -> inserir(tenantB, empresaB, HEX)).doesNotThrowAnyException();
    }

    @Test
    void fkCompostaRecusaTitularDeOutroTenant() {
        assertThatThrownBy(() -> inserir(tenantA, empresaB, HEX)).hasMessageContaining("foreign key");
    }

    @Test
    void cnpjForaDoFormatoRecusado() {
        String de = "2026-01-01T00:00:00Z";
        String ate = "2027-01-01T00:00:00Z";

        assertThatThrownBy(() -> inserir(tenantA, empresaA, "12abc34501de35", HEX, HEX, HEX, de, ate))
                .hasMessageContaining("check constraint");
        assertThatThrownBy(() -> inserir(tenantA, empresaA, "12ABC34501DEXX", HEX, HEX, HEX, de, ate))
                .hasMessageContaining("check constraint");
        assertThatCode(() -> inserir(tenantA, empresaA, CNPJ_ALFANUMERICO, HEX, HEX, HEX, de, ate))
                .doesNotThrowAnyException();
        assertThatCode(() -> inserir(tenantA, empresaA, "11222333000181", "b".repeat(64), HEX, HEX, de, ate))
                .doesNotThrowAnyException();
    }

    @Test
    void fingerprintEShaDasReferenciasSao64HexMinusculos() {
        String de = "2026-01-01T00:00:00Z";
        String ate = "2027-01-01T00:00:00Z";
        String maiusculo = "A".repeat(64);
        String curto = "a".repeat(63) + " ";

        assertThatThrownBy(() -> inserir(tenantA, empresaA, CNPJ_ALFANUMERICO, maiusculo, HEX, HEX, de, ate))
                .hasMessageContaining("check constraint");
        assertThatThrownBy(() -> inserir(tenantA, empresaA, CNPJ_ALFANUMERICO, HEX, maiusculo, HEX, de, ate))
                .hasMessageContaining("check constraint");
        assertThatThrownBy(() -> inserir(tenantA, empresaA, CNPJ_ALFANUMERICO, HEX, HEX, curto, de, ate))
                .hasMessageContaining("check constraint");
        assertThatThrownBy(() -> inserir(tenantA, empresaA, CNPJ_ALFANUMERICO, HEX, null, HEX, de, ate))
                .hasMessageContaining("null value");
    }

    @Test
    void validoAteAntesDeValidoDeRecusado() {
        assertThatThrownBy(() -> inserir(tenantA, empresaA, CNPJ_ALFANUMERICO, HEX, HEX, HEX,
                "2027-01-01T00:00:00Z", "2026-12-31T23:59:59Z"))
                .hasMessageContaining("check constraint");
        assertThatCode(() -> inserir(tenantA, empresaA, CNPJ_ALFANUMERICO, HEX, HEX, HEX,
                "2027-01-01T00:00:00Z", "2027-01-01T00:00:00Z"))
                .doesNotThrowAnyException();
    }
}
