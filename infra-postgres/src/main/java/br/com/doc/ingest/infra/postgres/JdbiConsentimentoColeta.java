package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.consentimento.ConsentimentoColeta;
import br.com.doc.ingest.domain.consentimento.FalhaConsentimentoException;
import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.core.JdbiException;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;

/**
 * {@link ConsentimentoColeta} em Postgres: chama a função {@code coleta_consentida} da V15, sem tenant fixado
 * (a função é {@code security definer} e só devolve booleano). A hora vem do {@link Clock}, por bind.
 * Falhas viram {@link FalhaConsentimentoException}, sem causa (inv. 13).
 */
public final class JdbiConsentimentoColeta implements ConsentimentoColeta {

    private final Jdbi jdbi;
    private final Clock clock;

    public JdbiConsentimentoColeta(Jdbi jdbi, Clock clock) {
        this.jdbi = jdbi;
        this.clock = clock;
    }

    @Override
    public boolean consentida(ChaveColeta chave) {
        try {
            return jdbi.withHandle(h -> h.createQuery("select coleta_consentida(:cnpj, :ambiente, :agora)")
                    .bind("cnpj", chave.cnpj().valor())
                    .bind("ambiente", chave.ambiente().name())
                    .bind("agora", Timestamp.from(clock.instant()))
                    .mapTo(Boolean.class)
                    .one());
        } catch (JdbiException e) {
            // A causa fica de fora: o texto do JDBI traz os binds (CNPJ), e o do Postgres, a linha (inv. 13).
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
