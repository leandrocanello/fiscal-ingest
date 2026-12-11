package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.push.FalhaRecebimentoException;
import br.com.doc.ingest.domain.push.RejeicaoRecebimento;
import br.com.doc.ingest.domain.push.ResultadosRecebimento;
import org.jdbi.v3.core.JdbiException;

import java.sql.SQLException;
import java.sql.Timestamp;

/**
 * {@link ResultadosRecebimento} em Postgres (V20 + V23). A rejeição é idempotente pelo índice único parcial
 * {@code where status = 'REJEITADO'}: o {@code on conflict do nothing} espera a transação concorrente e quem
 * perde devolve {@code false}. Tenant fixado (RLS) e FK composta {@code (tenant_id, recebimento_id)}: um
 * tenant não grava resultado para recebimento de outro.
 */
public final class JdbiResultadosRecebimento implements ResultadosRecebimento {

    private final TransacaoPorTenant transacao;

    public JdbiResultadosRecebimento(TransacaoPorTenant transacao) {
        this.transacao = transacao;
    }

    @Override
    public boolean rejeitar(RejeicaoRecebimento rejeicao) {
        try {
            return transacao.emTransacao(rejeicao.tenantId(), h -> h.createUpdate("""
                            insert into recebimento_resultado (tenant_id, recebimento_id, status, motivo, ocorrido_em)
                            values (:tenant, :recebimento, 'REJEITADO', :motivo, :ocorridoEm)
                            on conflict (recebimento_id) where status = 'REJEITADO' do nothing
                            """)
                    .bind("tenant", rejeicao.tenantId())
                    .bind("recebimento", rejeicao.recebimentoId())
                    .bind("motivo", rejeicao.motivo())
                    .bind("ocorridoEm", Timestamp.from(rejeicao.ocorridoEm()))
                    .execute() == 1);
        } catch (JdbiException e) {
            // Sem causa: o texto do JDBI traz os binds (inv. 13).
            throw new FalhaRecebimentoException(sqlState(e));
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
}
