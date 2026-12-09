package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.consentimento.Consentimento;
import br.com.doc.ingest.domain.consentimento.Consentimentos;
import br.com.doc.ingest.domain.consentimento.FalhaConsentimentoException;
import br.com.doc.ingest.domain.consentimento.Finalidade;
import br.com.doc.ingest.domain.consentimento.Revogacao;
import org.jdbi.v3.core.HandleCallback;
import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.core.JdbiException;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

/**
 * {@link Consentimentos} em Postgres (V14). Toda operação roda numa transação com o tenant fixado (RLS);
 * a hora vem sempre do {@link Clock}, por bind. A regra de vigência é a do domínio
 * ({@link Consentimento#vigenteEm}). Falhas viram {@link FalhaConsentimentoException}, sem causa (inv. 13).
 */
public final class JdbiConsentimentos implements Consentimentos {

    private final TransacaoPorTenant transacao;
    private final Clock clock;

    public JdbiConsentimentos(Jdbi jdbi, Clock clock) {
        this.transacao = new TransacaoPorTenant(jdbi);
        this.clock = clock;
    }

    @Override
    public long conceder(long tenantId, long empresaId, Finalidade finalidade, String escopo, String concedidoPor,
                         Instant validoAte, String evidenciaRef) {
        return noTenant(tenantId, h -> h.createUpdate("""
                        insert into consentimento (tenant_id, empresa_id, finalidade, escopo, concedido_por,
                                                   concedido_em, valido_ate, evidencia_ref)
                        values (:tenant, :empresa, :finalidade, :escopo, :por, :agora, :validoAte, :evidencia)
                        """)
                .bind("tenant", tenantId)
                .bind("empresa", empresaId)
                .bind("finalidade", finalidade.name())
                .bind("escopo", escopo)
                .bind("por", concedidoPor)
                .bind("agora", Timestamp.from(clock.instant()))
                .bind("validoAte", validoAte == null ? null : Timestamp.from(validoAte))
                .bind("evidencia", evidenciaRef)
                .executeAndReturnGeneratedKeys("id")
                .mapTo(Long.class)
                .one());
    }

    @Override
    public boolean revogar(long tenantId, long concessaoId, String revogadoPor) {
        return noTenant(tenantId, h -> {
            // A revogação copia os dados da concessão (DA-50); o autor da revogação fica em concedido_por.
            int gravadas = h.createUpdate("""
                            insert into consentimento (tenant_id, empresa_id, finalidade, escopo, concedido_por,
                                                       concedido_em, evidencia_ref, revoga_id, revogado_em)
                            select c.tenant_id, c.empresa_id, c.finalidade, c.escopo, :por,
                                   c.concedido_em, c.evidencia_ref, c.id, :agora
                            from consentimento c
                            where c.id = :id and c.tenant_id = :tenant and c.revoga_id is null
                            on conflict (revoga_id) do nothing
                            """)
                    .bind("tenant", tenantId)
                    .bind("id", concessaoId)
                    .bind("por", revogadoPor)
                    .bind("agora", Timestamp.from(clock.instant()))
                    .execute();
            if (gravadas == 0) {
                boolean existe = h.createQuery(
                                "select count(*) from consentimento where id = :id and tenant_id = :tenant and revoga_id is null")
                        .bind("id", concessaoId).bind("tenant", tenantId)
                        .mapTo(Long.class).one() > 0;
                if (!existe) {
                    throw new IllegalArgumentException("concessão inexistente para o tenant");
                }
            }
            return gravadas > 0;
        });
    }

    @Override
    public boolean vigente(long tenantId, long empresaId, Finalidade finalidade) {
        Instant agora = clock.instant();
        return noTenant(tenantId, h -> h.createQuery("""
                        select c.id, c.tenant_id, c.empresa_id, c.finalidade, c.escopo, c.concedido_por,
                               c.concedido_em, c.valido_ate, c.evidencia_ref,
                               r.concedido_por as revogado_por, r.revogado_em
                        from consentimento c
                        left join consentimento r on r.revoga_id = c.id and r.tenant_id = c.tenant_id
                        where c.tenant_id = :tenant and c.empresa_id = :empresa
                          and c.finalidade = :finalidade and c.revoga_id is null
                        """)
                .bind("tenant", tenantId)
                .bind("empresa", empresaId)
                .bind("finalidade", finalidade.name())
                .map((rs, ctx) -> {
                    var concessao = new Consentimento(rs.getLong("id"), rs.getLong("tenant_id"), rs.getLong("empresa_id"),
                            Finalidade.valueOf(rs.getString("finalidade")), rs.getString("escopo"),
                            rs.getString("concedido_por"), rs.getTimestamp("concedido_em").toInstant(),
                            rs.getTimestamp("valido_ate") == null ? null : rs.getTimestamp("valido_ate").toInstant(),
                            rs.getString("evidencia_ref"));
                    Optional<Revogacao> revogacao = rs.getTimestamp("revogado_em") == null
                            ? Optional.empty()
                            : Optional.of(new Revogacao(concessao.id(), rs.getString("revogado_por"),
                                    rs.getTimestamp("revogado_em").toInstant()));
                    return concessao.vigenteEm(agora, revogacao);
                })
                .list()
                .stream().anyMatch(Boolean::booleanValue));
    }

    private <R> R noTenant(long tenantId, HandleCallback<R, RuntimeException> acao) {
        try {
            return transacao.emTransacao(tenantId, acao);
        } catch (JdbiException e) {
            // A causa fica de fora: o texto do JDBI traz os binds, e o do Postgres, a linha (inv. 13).
            throw new FalhaConsentimentoException(sqlState(e));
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
