package br.com.doc.ingest.cli;

import br.com.doc.ingest.infra.postgres.Migracoes;

import javax.sql.DataSource;
import java.io.PrintStream;
import java.sql.SQLException;
import java.util.Arrays;

/**
 * Parte "banco" do {@code preparar} (DA-97): aplica as migrations com o login de dono e cria (ou atualiza a
 * senha de) o login do worker, que herda de {@code fiscal_app} (sem superuser, sem BYPASSRLS). O DDL é montado
 * pelo próprio Postgres com {@code format('%I', '%L')}: nenhum valor cru é concatenado. Nunca imprime a senha.
 */
final class PrepararBanco {

    private final DataSource dono;
    private final String usuario;
    private final char[] senha;
    private final PrintStream saida;
    private final PrintStream erro;

    PrepararBanco(DataSource dono, String usuario, char[] senha, PrintStream saida, PrintStream erro) {
        this.dono = dono;
        this.usuario = usuario;
        this.senha = senha;
        this.saida = saida;
        this.erro = erro;
    }

    int executar() {
        try {
            int aplicadas = Migracoes.aplicar(dono);
            saida.println("Migrations aplicadas: " + aplicadas);
            garantirLogin();
            saida.println("Login do worker pronto: " + usuario);
            return 0;
        } catch (RuntimeException | SQLException e) {
            // Só o tipo: a mensagem do driver pode ecoar a URL ou o usuário, e nunca deve ter a senha.
            erro.println("Falha ao preparar o banco (" + e.getClass().getSimpleName() + ")");
            return 1;
        } finally {
            Arrays.fill(senha, '\0');
        }
    }

    private void garantirLogin() throws SQLException {
        String senhaTexto = new String(senha);
        try (var c = dono.getConnection()) {
            boolean existe;
            try (var ps = c.prepareStatement("select exists (select 1 from pg_roles where rolname = ?)")) {
                ps.setString(1, usuario);
                try (var rs = ps.executeQuery()) {
                    rs.next();
                    existe = rs.getBoolean(1);
                }
            }
            String modelo = existe
                    ? "select format('alter role %I login nosuperuser nobypassrls password %L', ?::text, ?::text)"
                    : "select format('create role %I login nosuperuser nobypassrls password %L in role fiscal_app',"
                            + " ?::text, ?::text)";
            String ddl;
            try (var ps = c.prepareStatement(modelo)) {
                ps.setString(1, usuario);
                ps.setString(2, senhaTexto);
                try (var rs = ps.executeQuery()) {
                    rs.next();
                    ddl = rs.getString(1);
                }
            }
            try (var st = c.createStatement()) {
                st.execute(ddl);
            }
        }
    }
}
