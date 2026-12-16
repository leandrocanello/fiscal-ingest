package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.push.EmpresasDoAgente;
import br.com.doc.ingest.domain.push.FalhaAtivacaoException;
import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.core.JdbiException;

import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;

/**
 * {@link EmpresasDoAgente} em Postgres (V27). Roda com o tenant fixado ({@link TransacaoPorTenant}), para a RLS
 * valer; falhas viram {@link FalhaAtivacaoException} sem causa (o texto do JDBI traz os binds — inv. 13).
 */
public final class JdbiEmpresasDoAgente implements EmpresasDoAgente {

    private final TransacaoPorTenant transacao;

    public JdbiEmpresasDoAgente(Jdbi jdbi) {
        this.transacao = new TransacaoPorTenant(Objects.requireNonNull(jdbi, "jdbi"));
    }

    @Override
    public Optional<Long> empresaDoAgente(long tenantId, long agenteId, Cnpj cnpj) {
        Objects.requireNonNull(cnpj, "cnpj");
        try {
            return transacao.emTransacao(tenantId, h -> h.createQuery("select e.id from agente_empresa ae "
                            + "join empresa e on e.tenant_id = ae.tenant_id and e.id = ae.empresa_id "
                            + "where ae.tenant_id = :t and ae.agente_id = :a and e.cnpj = :c and e.ativo")
                    .bind("t", tenantId).bind("a", agenteId).bind("c", cnpj.valor())
                    .mapTo(Long.class).findOne());
        } catch (JdbiException e) {
            throw new FalhaAtivacaoException(sqlState(e));
        }
    }

    private static String sqlState(Throwable falha) {
        for (Throwable t = falha; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
        }
        return "desconhecido";
    }

    @Override
    public String toString() {
        return "JdbiEmpresasDoAgente";
    }
}
