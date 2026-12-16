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

/** Restrições de {@code feed} e {@code feed_sequencia} (V22, §11.3, DA-77, DA-78). Superuser, schema próprio. */
class FeedEsquemaTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final String CHAVE = "35260111222333000181550010000000011000000011";

    private Jdbi jdbi;
    private long tenantA;
    private long tenantB;
    private long empresaA;
    private long empresaB;
    private long documentoA;
    private long documentoB;

    @BeforeEach
    void prepara() {
        DataSource ds = dataSourceNoSchema("feed_esquema_" + CONTADOR.incrementAndGet());
        Migracoes.aplicar(ds);
        jdbi = Jdbi.create(ds);
        tenantA = jdbi.withHandle(CertificadoRlsTest::novoTenant);
        tenantB = jdbi.withHandle(CertificadoRlsTest::novoTenant);
        empresaA = jdbi.withHandle(h -> CertificadoRlsTest.novaEmpresa(h, tenantA));
        empresaB = jdbi.withHandle(h -> CertificadoRlsTest.novaEmpresa(h, tenantB));
        documentoA = jdbi.withHandle(h -> novoDocumento(h, tenantA));
        documentoB = jdbi.withHandle(h -> novoDocumento(h, tenantB));
    }

    static long novoDocumento(Handle h, long tenant) {
        return h.createUpdate("insert into documento (tenant_id, chave_acesso, modelo, situacao, so_declarado, atualizado_em) "
                        + "values (:t, :c, '55', 'AUTORIZADA', false, now())")
                .bind("t", tenant).bind("c", CHAVE)
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
    }

    static int inserirItem(Handle h, long seq, long tenant, long empresa, long documento, String tipo, String origem) {
        return h.createUpdate("insert into feed (seq, tenant_id, empresa_id, documento_id, tipo_mudanca, ocorrido_em, "
                        + "origem_idempotencia) values (:s, :t, :e, :d, :tipo, now(), :o)")
                .bind("s", seq).bind("t", tenant).bind("e", empresa).bind("d", documento)
                .bind("tipo", tipo).bind("o", origem)
                .execute();
    }

    private void inserir(long seq, long tenant, long empresa, long documento, String origem) {
        jdbi.useHandle(h -> inserirItem(h, seq, tenant, empresa, documento, "RECEBIDO", origem));
    }

    private long conta(String sql) {
        return jdbi.withHandle(h -> h.createQuery(sql).mapTo(Long.class).one());
    }

    @Test
    void insereItemEContadorComecaEmZero() {
        assertThat(conta("select ultimo from feed_sequencia where id = 1")).isZero();
        assertThat(conta("select count(*) from feed_sequencia")).isEqualTo(1);

        inserir(1, tenantA, empresaA, documentoA, "catalogo:1:1:RECEBIDO");

        assertThat(conta("select count(*) from feed")).isEqualTo(1);
    }

    @Test
    void contadorSoTemALinhaUmENuncaNegativo() {
        assertThatThrownBy(() -> jdbi.useHandle(h -> h.execute("insert into feed_sequencia (id, ultimo) values (2, 0)")))
                .hasMessageContaining("check constraint");
        assertThatThrownBy(() -> jdbi.useHandle(h -> h.execute("update feed_sequencia set ultimo = -1 where id = 1")))
                .hasMessageContaining("check constraint");
    }

    @Test
    void seqDuplicadoRecusado() {
        inserir(1, tenantA, empresaA, documentoA, "catalogo:1:1:RECEBIDO");

        assertThatThrownBy(() -> inserir(1, tenantB, empresaB, documentoB, "catalogo:2:2:RECEBIDO"))
                .hasMessageContaining("duplicate key");
    }

    @Test
    void origemIdempotenciaUnica() {
        inserir(1, tenantA, empresaA, documentoA, "catalogo:1:1:RECEBIDO");

        assertThatThrownBy(() -> inserir(2, tenantA, empresaA, documentoA, "catalogo:1:1:RECEBIDO"))
                .hasMessageContaining("duplicate key");
        assertThatCode(() -> inserir(2, tenantA, empresaA, documentoA, "catalogo:1:1:ATUALIZADO"))
                .doesNotThrowAnyException();
    }

    @Test
    void tipoMudancaForaDoEnumRecusado() {
        assertThatThrownBy(() -> jdbi.useHandle(h ->
                inserirItem(h, 1, tenantA, empresaA, documentoA, "APAGADO", "catalogo:1:1:APAGADO")))
                .hasMessageContaining("check constraint");
    }

    @Test
    void fkCompostaRecusaEmpresaOuDocumentoDeOutroTenant() {
        assertThatThrownBy(() -> inserir(1, tenantA, empresaB, documentoA, "catalogo:1:1:RECEBIDO"))
                .hasMessageContaining("foreign key");
        assertThatThrownBy(() -> inserir(1, tenantA, empresaA, documentoB, "catalogo:1:1:RECEBIDO"))
                .hasMessageContaining("foreign key");

        assertThat(conta("select count(*) from feed")).isZero();
    }

    @Test
    void updateEDeleteRecusados() {
        inserir(1, tenantA, empresaA, documentoA, "catalogo:1:1:RECEBIDO");

        assertThatThrownBy(() -> jdbi.useHandle(h -> h.execute("update feed set tipo_mudanca = 'ATUALIZADO'")))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbi.useHandle(h -> h.execute("delete from feed")))
                .hasMessageContaining("append-only");

        assertThat(conta("select count(*) from feed where tipo_mudanca = 'RECEBIDO'")).isEqualTo(1);
    }
}
