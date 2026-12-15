package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.catalogo.PaginaChavesSaida;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Isolamento por tenant (ADR-013, §13) da consulta "chaves de saída sem XML" (DA-104). Semeia como
 * superuser e consulta como login sem superuser que herda de {@code fiscal_app}. Além da porta, roda o
 * próprio SQL da consulta com o tenant da transação diferente do bind, para provar que quem barra é a
 * RLS e não só o {@code where} explícito.
 */
class ChavesSaidaSemXmlRlsTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final String CHAVE = "35260111222333000181550010000000011000000011";

    private Jdbi admin;
    private Jdbi app;
    private JdbiChavesSaidaSemXml consulta;
    private Semente a;
    private Semente b;

    private record Semente(long tenant, long empresa, long documento) {
    }

    @BeforeEach
    void prepara() {
        String schema = "chaves_saida_rls_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        app = UsuarioAppCatalogo.jdbi(admin, schema);
        consulta = new JdbiChavesSaidaSemXml(app);
        a = semear("Escritório A", "11222333000181", "a");
        b = semear("Escritório B", "22333444000181", "b");
    }

    /** Documento SO_CHAVE com vínculo SAÍDA e um arquivo EVENTO oficial: entra na lista do seu tenant. */
    private Semente semear(String nome, String cnpj, String sha) {
        return admin.inTransaction(h -> {
            long tenant = h.createUpdate("insert into tenant (nome) values (:n)").bind("n", nome)
                    .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
            long empresa = h.createUpdate("insert into empresa (tenant_id, cnpj, raiz_cnpj, razao_social, tipo, ambiente) "
                            + "values (:t, :c, substr(:c, 1, 8), 'x', 'EMPRESA', 'PRODUCAO')")
                    .bind("t", tenant).bind("c", cnpj)
                    .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
            long documento = h.createUpdate("insert into documento (tenant_id, chave_acesso, modelo, situacao, so_declarado, atualizado_em) "
                            + "values (:t, :c, '55', 'SO_CHAVE', false, now())")
                    .bind("t", tenant).bind("c", CHAVE)
                    .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
            long arquivo = h.createUpdate("insert into arquivo (tenant_id, documento_id, tipo, evento_tipo, evento_seq, blob_ref, sha256, recebido_em) "
                            + "values (:t, :d, 'EVENTO', '110110', 1, 'doc/x.xml.gz', :s, now())")
                    .bind("t", tenant).bind("d", documento).bind("s", sha.repeat(64))
                    .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
            h.createUpdate("insert into documento_empresa (tenant_id, documento_id, empresa_id, direcao) "
                            + "values (:t, :d, :e, 'SAIDA')")
                    .bind("t", tenant).bind("d", documento).bind("e", empresa).execute();
            h.createUpdate("insert into proveniencia (tenant_id, arquivo_id, origem, confianca, recebimento_id, recebido_em) "
                            + "values (:t, :a, 'UPLOAD', 'DECLARADO', 1, now())")
                    .bind("t", tenant).bind("a", arquivo).execute();
            return new Semente(tenant, empresa, documento);
        });
    }

    private static long contarPendentesCru(Handle h, Semente alvo) {
        return h.createQuery("select count(*) " + JdbiChavesSaidaSemXml.PENDENTES)
                .bind("tenant", alvo.tenant()).bind("empresa", alvo.empresa())
                .mapTo(Long.class).one();
    }

    @Test
    void tenantBNaoVeChavesDoTenantA() {
        assertThat(consulta.contar(a.tenant(), a.empresa())).isEqualTo(1);
        assertThat(consulta.listar(a.tenant(), a.empresa(), Optional.empty(), PaginaChavesSaida.LIMITE_MAXIMO)
                .itens()).extracting(i -> i.documentoId()).containsExactly(a.documento());

        // Pela porta: o tenant B pedindo a empresa de A não recebe nada.
        assertThat(consulta.listar(b.tenant(), a.empresa(), Optional.empty(), PaginaChavesSaida.LIMITE_MAXIMO)
                .itens()).isEmpty();
        assertThat(consulta.contar(b.tenant(), a.empresa())).isZero();

        // SQL cru: transação no tenant B, binds do tenant A → a RLS esconde as linhas de A.
        long vistoPorB = app.inTransaction(h -> {
            h.createQuery("select set_config('app.tenant_id', :t, true)")
                    .bind("t", Long.toString(b.tenant())).mapTo(String.class).one();
            return contarPendentesCru(h, a);
        });
        assertThat(vistoPorB).isZero();
    }

    @Test
    void semTenantNaTransacaoDevolveVazio() {
        long semTenant = app.inTransaction(h -> contarPendentesCru(h, a));
        long comTenantVazio = app.inTransaction(h -> {
            h.createQuery("select set_config('app.tenant_id', '', true)").mapTo(String.class).one();
            return contarPendentesCru(h, a);
        });

        assertThat(semTenant).isZero();
        assertThat(comTenantVazio).isZero();
    }
}
