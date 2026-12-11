package br.com.doc.ingest.cli;

import br.com.doc.ingest.domain.consentimento.Finalidade;
import br.com.doc.ingest.infra.postgres.JdbiConsentimentos;
import br.com.doc.ingest.infra.postgres.TransacaoPorTenant;
import org.jdbi.v3.core.Jdbi;

import javax.sql.DataSource;
import java.io.PrintStream;
import java.time.Clock;

/**
 * {@code consentimento}: concede (só {@code insert}, append-only, inv. 6) o consentimento da empresa, com a
 * evidência (contrato) e o operador obrigatórios (§7.1, §14). Cada execução cria uma linha nova.
 */
final class ComandoConsentimento implements Comando {

    private final Jdbi jdbi;
    private final Clock clock;
    private final PrintStream saida;
    private final PrintStream erro;

    ComandoConsentimento(DataSource dono, Clock clock, PrintStream saida, PrintStream erro) {
        this.jdbi = Jdbi.create(dono);
        this.clock = clock;
        this.saida = saida;
        this.erro = erro;
    }

    @Override
    public int executar(Argumentos a) {
        long tenant;
        long empresa;
        Finalidade finalidade;
        try {
            tenant = Long.parseLong(a.valor("tenant").orElseThrow());
            empresa = Long.parseLong(a.valor("empresa").orElseThrow());
            finalidade = Finalidade.valueOf(a.valor("finalidade").orElseThrow());
        } catch (IllegalArgumentException e) {
            erro.println("Opções inválidas: --tenant e --empresa numéricos; --finalidade entre "
                    + java.util.Arrays.toString(Finalidade.values()));
            return 2;
        }
        String evidencia = a.valor("evidencia").orElseThrow();
        String operador = a.valor("operador").orElseThrow();
        if (evidencia.isBlank() || operador.isBlank()) {
            erro.println("--evidencia e --operador não podem ser vazios");
            return 2;
        }
        try {
            boolean existe = new TransacaoPorTenant(jdbi).emTransacao(tenant, h ->
                    h.createQuery("select count(*) from empresa where id = :e and tenant_id = :t")
                            .bind("e", empresa).bind("t", tenant).mapTo(Long.class).one() > 0);
            if (!existe) {
                erro.println("Empresa inexistente para o tenant informado");
                return 1;
            }
            long id = new JdbiConsentimentos(jdbi, clock)
                    .conceder(tenant, empresa, finalidade, "TOTAL", operador, null, evidencia);
            saida.println(id);
            return 0;
        } catch (RuntimeException e) {
            erro.println("Falha ao conceder o consentimento (" + e.getClass().getSimpleName() + ")");
            return 1;
        }
    }
}
