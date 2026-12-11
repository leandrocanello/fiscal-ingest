package br.com.doc.ingest.cli;

import javax.sql.DataSource;
import java.io.PrintStream;
import java.sql.SQLException;

/** {@code tenant --nome X}: cria o tenant e imprime o id. */
final class ComandoTenant implements Comando {

    private final DataSource dono;
    private final PrintStream saida;
    private final PrintStream erro;

    ComandoTenant(DataSource dono, PrintStream saida, PrintStream erro) {
        this.dono = dono;
        this.saida = saida;
        this.erro = erro;
    }

    @Override
    public int executar(Argumentos argumentos) {
        String nome = argumentos.valor("nome").orElseThrow();
        try (var c = dono.getConnection();
             var ps = c.prepareStatement("insert into tenant (nome) values (?) returning id")) {
            ps.setString(1, nome);
            try (var rs = ps.executeQuery()) {
                rs.next();
                saida.println(rs.getLong(1));
            }
            return 0;
        } catch (SQLException | RuntimeException e) {
            erro.println("Falha ao criar o tenant (" + e.getClass().getSimpleName() + ")");
            return 1;
        }
    }
}
