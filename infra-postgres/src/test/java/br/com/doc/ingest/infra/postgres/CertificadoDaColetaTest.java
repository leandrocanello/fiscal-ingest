package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Função {@code certificado_da_coleta} (V24, DA-90): depois do claim, o worker precisa de
 * {@code (tenant_id, certificado_id)} para abrir o cofre, mas a coleta não tem tenant (§8.1) e a
 * {@code certificado} tem RLS forçada. A função devolve só os dois ids. Sempre como usuário sem superuser.
 */
class CertificadoDaColetaTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final ChaveColeta CHAVE =
            new ChaveColeta(new FonteId("nfe-an"), new Cnpj("11222333000181"), Ambiente.HOMOLOGACAO);

    private Jdbi admin;
    private Jdbi app;
    private String schema;

    @BeforeEach
    void prepara() {
        schema = "cert_da_coleta_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        app = UsuarioAppCatalogo.jdbi(admin, schema);
    }

    private long[] certificadoNovo() {
        return admin.withHandle(h -> {
            long tenant = CertificadoRlsTest.novoTenant(h);
            long empresa = CertificadoRlsTest.novaEmpresa(h, tenant);
            CertificadoRlsTest.inserir(h, tenant, empresa, "a".repeat(64));
            long id = h.createQuery("select max(id) from certificado").mapTo(Long.class).one();
            return new long[] {tenant, id};
        });
    }

    private void estado(ChaveColeta chave, Long certificadoId) {
        admin.useHandle(h -> h.createUpdate("""
                        insert into estado_coleta (fonte, cnpj_consultado, ambiente, certificado_id)
                        values (:f, :c, :a, :cert)""")
                .bind("f", chave.fonte().id()).bind("c", chave.cnpj().valor())
                .bind("a", chave.ambiente().name()).bind("cert", certificadoId)
                .execute());
    }

    @Test
    void devolveTenantECertificadoDoEstadoColetaSemTenantNaSessao() {
        long[] cert = certificadoNovo();
        estado(CHAVE, cert[1]);

        var achado = new JdbiCertificadoDaColeta(app).buscar(CHAVE);

        assertThat(achado).contains(new JdbiCertificadoDaColeta.Referencia(cert[0], cert[1]));
    }

    @Test
    void vazioSemCertificadoNoEstado() {
        estado(CHAVE, null);

        assertThat(new JdbiCertificadoDaColeta(app).buscar(CHAVE)).isEmpty();
    }

    @Test
    void vazioSemEstadoColeta() {
        certificadoNovo();

        assertThat(new JdbiCertificadoDaColeta(app).buscar(CHAVE)).isEmpty();
    }

    @Test
    void respeitaFonteEAmbienteDaChave() {
        long[] cert = certificadoNovo();
        estado(CHAVE, cert[1]);
        var outroAmbiente = new ChaveColeta(CHAVE.fonte(), CHAVE.cnpj(), Ambiente.PRODUCAO);
        var outraFonte = new ChaveColeta(new FonteId("outra"), CHAVE.cnpj(), CHAVE.ambiente());

        var porta = new JdbiCertificadoDaColeta(app);

        assertThat(porta.buscar(outroAmbiente)).isEmpty();
        assertThat(porta.buscar(outraFonte)).isEmpty();
    }

    @Test
    void appSemTenantContinuaSemLerCertificadoDireto() {
        long[] cert = certificadoNovo();
        estado(CHAVE, cert[1]);

        long visiveis = app.withHandle(h -> h.createQuery("select count(*) from certificado").mapTo(Long.class).one());

        assertThat(visiveis).isZero();
    }

    @Test
    void funcaoNaoEhExecutavelPorPublic() {
        Boolean publicExecuta = admin.withHandle(h -> h.createQuery("""
                        select p.proacl is null
                               or exists (select 1 from aclexplode(p.proacl) a
                                          where a.grantee = 0 and a.privilege_type = 'EXECUTE')
                        from pg_proc p join pg_namespace n on n.oid = p.pronamespace
                        where p.proname = 'certificado_da_coleta' and n.nspname = :s""")
                .bind("s", schema).mapTo(Boolean.class).one());

        assertThat(publicExecuta).isFalse();
    }

    @Test
    void funcaoSecurityDefinerDoPapelVigiaComSearchPathFixo() {
        record Funcao(boolean definer, String dono, String config) {
        }
        Funcao f = admin.withHandle(h -> h.createQuery("""
                        select p.prosecdef as definer, pg_get_userbyid(p.proowner) as dono,
                               array_to_string(p.proconfig, ',') as config
                        from pg_proc p join pg_namespace n on n.oid = p.pronamespace
                        where p.proname = 'certificado_da_coleta' and n.nspname = :s""")
                .bind("s", schema)
                .map((rs, ctx) -> new Funcao(rs.getBoolean("definer"), rs.getString("dono"), rs.getString("config")))
                .one());

        assertThat(f.definer()).isTrue();
        assertThat(f.dono()).isEqualTo("fiscal_vigia_certificado");
        assertThat(f.config()).isEqualTo("search_path=" + schema + ", pg_temp");
    }
}
