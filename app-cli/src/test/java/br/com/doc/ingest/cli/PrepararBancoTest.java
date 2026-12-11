package br.com.doc.ingest.cli;

import br.com.doc.ingest.infra.postgres.PostgresTestBase;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

import javax.sql.DataSource;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

/** E4-S08: `preparar` (parte banco) aplica migrations e cria o login do worker (DA-97). */
class PrepararBancoTest extends PostgresTestBase {

    private static final String SENHA = "senha-sintetica-do-worker-123";

    private final ByteArrayOutputStream bufSaida = new ByteArrayOutputStream();
    private final ByteArrayOutputStream bufErro = new ByteArrayOutputStream();

    private PrepararBanco preparar(DataSource dono, String usuario) {
        return new PrepararBanco(dono, usuario, SENHA.toCharArray(),
                new PrintStream(bufSaida), new PrintStream(bufErro));
    }

    private DataSource comoLogin(String schema, String usuario, String senha) {
        PGSimpleDataSource dono = (PGSimpleDataSource) dataSource();
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setUrl(dono.getUrl());
        ds.setUser(usuario);
        ds.setPassword(senha);
        ds.setCurrentSchema(schema);
        return ds;
    }

    @Test
    void criaLoginSemPrivilegioEAplicaMigrations() throws SQLException {
        String schema = "preparar_a";
        DataSource dono = dataSourceNoSchema(schema);

        assertThat(preparar(dono, "worker_prep_a").executar()).isZero();

        try (var c = comoLogin(schema, "worker_prep_a", SENHA).getConnection();
             var st = c.createStatement()) {
            try (var rs = st.executeQuery("select count(*) from estado_coleta")) {
                assertThat(rs.next()).isTrue();
            }
            try (var rs = st.executeQuery("select count(*) from tenant")) {
                rs.next();
                assertThat(rs.getLong(1)).as("RLS sem app.tenant_id: zero linhas").isZero();
            }
        }
        try (var c = dataSource().getConnection(); var st = c.createStatement();
             var rs = st.executeQuery("select rolsuper, rolbypassrls, rolcanlogin from pg_roles "
                     + "where rolname = 'worker_prep_a'")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getBoolean(1)).isFalse();
            assertThat(rs.getBoolean(2)).isFalse();
            assertThat(rs.getBoolean(3)).isTrue();
        }
    }

    @Test
    void rodarDuasVezesNaoFalhaENaoDuplica() throws SQLException {
        String schema = "preparar_b";
        DataSource dono = dataSourceNoSchema(schema);

        assertThat(preparar(dono, "worker_prep_b").executar()).isZero();
        assertThat(preparar(dono, "worker_prep_b").executar()).isZero();

        try (var c = dataSource().getConnection(); var st = c.createStatement();
             var rs = st.executeQuery("select count(*) from pg_roles where rolname = 'worker_prep_b'")) {
            rs.next();
            assertThat(rs.getLong(1)).isEqualTo(1);
        }
        try (var c = comoLogin(schema, "worker_prep_b", SENHA).getConnection()) {
            assertThat(c.isValid(2)).isTrue();
        }
    }

    @Test
    void saidaENuncaTrazASenha() {
        DataSource dono = dataSourceNoSchema("preparar_c");
        preparar(dono, "worker_prep_c").executar();
        assertThat(bufSaida.toString() + bufErro).doesNotContain(SENHA);
    }

    @Test
    void falhaDeConexaoSaiComUmESemSenha() {
        PGSimpleDataSource ruim = new PGSimpleDataSource();
        ruim.setUrl("jdbc:postgresql://127.0.0.1:1/nada?connectTimeout=1");
        ruim.setUser("x");
        ruim.setPassword(SENHA);

        assertThat(preparar(ruim, "worker_prep_d").executar()).isEqualTo(1);
        assertThat(bufSaida.toString() + bufErro).doesNotContain(SENHA).isNotBlank();
    }
}
