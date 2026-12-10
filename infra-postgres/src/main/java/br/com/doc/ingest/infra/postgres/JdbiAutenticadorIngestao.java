package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.push.AutenticadorIngestao;
import br.com.doc.ingest.domain.push.CredencialAgente;
import br.com.doc.ingest.domain.push.FalhaAutenticacaoException;
import br.com.doc.ingest.domain.push.OrigemAutenticada;
import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.core.JdbiException;

import java.sql.SQLException;
import java.util.Optional;

/**
 * {@link AutenticadorIngestao} em Postgres (V21; DA-70). Calcula o SHA-256 do token em memória e consulta a
 * função {@code autenticar_agente}, sem tenant fixado; o token nunca vai ao banco nem a mensagens de erro.
 */
public final class JdbiAutenticadorIngestao implements AutenticadorIngestao {

    private final Jdbi jdbi;

    public JdbiAutenticadorIngestao(Jdbi jdbi) {
        this.jdbi = jdbi;
    }

    @Override
    public Optional<OrigemAutenticada> autenticar(char[] token) {
        if (token == null || token.length == 0) {
            return Optional.empty();
        }
        String hash = CredencialAgente.hashDe(token);
        try {
            return jdbi.withHandle(h -> h.createQuery("select agente_id, tenant_id from autenticar_agente(:hash)")
                    .bind("hash", hash)
                    .map((rs, ctx) -> OrigemAutenticada.agente(rs.getLong("tenant_id"), rs.getLong("agente_id")))
                    .findOne());
        } catch (JdbiException e) {
            // Sem causa: o texto do JDBI traz os binds (o hash) — inv. 13.
            throw new FalhaAutenticacaoException(sqlState(e));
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
        return "JdbiAutenticadorIngestao";
    }
}
