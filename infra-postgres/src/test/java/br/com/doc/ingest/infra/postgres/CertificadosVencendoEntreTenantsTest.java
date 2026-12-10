package br.com.doc.ingest.infra.postgres;

import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Função {@code certificados_vencendo_ate} (V15, DA-68): a porta {@code vencendoAte} lê todos os tenants, e a
 * RLS forçada da {@code certificado} não deixa o {@code fiscal_app} fazer isso sem {@code app.tenant_id}. A
 * leitura passa por um papel próprio, sem login, como a V11. Sempre como usuário sem superuser.
 */
class CertificadosVencendoEntreTenantsTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final List<String> COLUNAS = List.of("id", "tenant_id", "titular_empresa_id", "cnpj",
            "fingerprint", "pfx_cifrado_ref", "pfx_cifrado_sha256", "senha_cifrada_ref", "senha_cifrada_sha256",
            "valido_de", "valido_ate", "enviado_em", "enviado_por");

    private Jdbi admin;
    private Jdbi app;
    private String schema;

    @BeforeEach
    void prepara() {
        schema = "cert_vencendo_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        app = UsuarioAppCatalogo.jdbi(admin, schema);
    }

    private long certificado(String validoAte, char marca) {
        return admin.withHandle(h -> {
            long tenant = CertificadoRlsTest.novoTenant(h);
            long empresa = CertificadoRlsTest.novaEmpresa(h, tenant);
            return h.createUpdate("""
                            insert into certificado (tenant_id, titular_empresa_id, cnpj, fingerprint,
                                                     pfx_cifrado_ref, pfx_cifrado_sha256, senha_cifrada_ref, senha_cifrada_sha256,
                                                     valido_de, valido_ate, enviado_em, enviado_por)
                            values (:t, :e, '12ABC34501DE35', :f, 'cofre/pfx', :s, 'cofre/senha', :s,
                                    '2026-01-01T00:00:00Z', cast(:ate as timestamptz), now(), 'teste')""")
                    .bind("t", tenant).bind("e", empresa).bind("f", String.valueOf(marca).repeat(64))
                    .bind("s", "c".repeat(64)).bind("ate", validoAte)
                    .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
        });
    }

    @Test
    void devolveDeTodosOsTenantsAteOLimiteInclusive() {
        long antes = certificado("2026-12-01T00:00:00Z", 'a');
        long noLimite = certificado("2027-01-01T00:00:00Z", 'b');
        certificado("2027-01-01T00:00:01Z", 'd');

        List<Long> ids = app.withHandle(h -> h.createQuery(
                        "select id from certificados_vencendo_ate(cast('2027-01-01T00:00:00Z' as timestamptz))")
                .mapTo(Long.class).list());

        assertThat(ids).containsExactly(antes, noLimite);
    }

    @Test
    void devolveAsColunasDoCertificadoGuardado() {
        certificado("2026-12-01T00:00:00Z", 'a');

        List<String> colunas = app.withHandle(h -> h.createQuery(
                        "select * from certificados_vencendo_ate(cast('2027-01-01T00:00:00Z' as timestamptz))")
                .scanResultSet((rs, ctx) -> {
                    var meta = rs.get().getMetaData();
                    List<String> lista = new java.util.ArrayList<>();
                    for (int i = 1; i <= meta.getColumnCount(); i++) {
                        lista.add(meta.getColumnLabel(i));
                    }
                    return lista;
                }));

        assertThat(colunas).containsExactlyElementsOf(COLUNAS);
    }

    @Test
    void papelAppSemTenantNaoLeATabelaDireto() {
        certificado("2026-12-01T00:00:00Z", 'a');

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
                        where p.proname = 'certificados_vencendo_ate' and n.nspname = :s""")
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
                        where p.proname = 'certificados_vencendo_ate' and n.nspname = :s""")
                .bind("s", schema)
                .map((rs, ctx) -> new Funcao(rs.getBoolean("definer"), rs.getString("dono"), rs.getString("config")))
                .one());

        assertThat(f.definer()).isTrue();
        assertThat(f.dono()).isEqualTo("fiscal_vigia_certificado");
        assertThat(f.config()).isEqualTo("search_path=" + schema + ", pg_temp");
    }

    @Test
    void papelVigiaSoLeAsColunasNecessarias() {
        String tabela = schema + ".certificado";
        admin.useHandle(h -> {
            assertThat(h.createQuery("select rolcanlogin or rolsuper or rolbypassrls from pg_roles "
                    + "where rolname = 'fiscal_vigia_certificado'").mapTo(Boolean.class).one()).isFalse();
            // Grant por coluna, nunca na tabela inteira: coluna nova não fica legível sozinha.
            for (String privilegio : List.of("SELECT", "INSERT", "UPDATE", "DELETE", "TRUNCATE")) {
                assertThat(temNaTabela(h, tabela, privilegio)).as(privilegio).isFalse();
            }
            List<String> legiveis = h.createQuery("""
                            select column_name from information_schema.columns
                            where table_schema = :s and table_name = 'certificado'
                              and has_column_privilege('fiscal_vigia_certificado', :t, column_name, 'SELECT')
                            order by ordinal_position""")
                    .bind("s", schema).bind("t", tabela).mapTo(String.class).list();
            assertThat(legiveis).containsExactlyElementsOf(COLUNAS);
            List<String> alteraveis = h.createQuery("""
                            select column_name from information_schema.columns
                            where table_schema = :s and table_name = 'certificado'
                              and (has_column_privilege('fiscal_vigia_certificado', :t, column_name, 'INSERT')
                                   or has_column_privilege('fiscal_vigia_certificado', :t, column_name, 'UPDATE'))""")
                    .bind("s", schema).bind("t", tabela).mapTo(String.class).list();
            assertThat(alteraveis).isEmpty();
        });
    }

    private static boolean temNaTabela(Handle h, String tabela, String privilegio) {
        return h.createQuery("select has_table_privilege('fiscal_vigia_certificado', :t, :p)")
                .bind("t", tabela).bind("p", privilegio).mapTo(Boolean.class).one();
    }
}
