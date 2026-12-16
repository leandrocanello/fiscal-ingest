package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.ledger.EntradaLedger;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import org.jdbi.v3.core.Handle;

import java.sql.Timestamp;
import java.time.Instant;

/**
 * SQL do {@code ledger_nsu} compartilhado por {@link JdbiNsuLedger} e {@link JdbiEstadoColeta}:
 * inserção idempotente em que o primeiro status prevalece (ADR-005).
 */
final class LedgerSql {

    private LedgerSql() {
    }

    static void inserir(Handle h, FonteId fonte, Cnpj cnpj, Ambiente ambiente,
                        EntradaLedger entrada, Instant recebidoEm) {
        inserir(h, fonte, cnpj, ambiente, entrada, recebidoEm, null);
    }

    /**
     * Mesmo insert, ligando a linha à tentativa que a trouxe. Devolve {@code true} só se a linha for nova
     * ({@code on conflict do nothing}): quem chama decide se publica a mensagem.
     */
    static boolean inserir(Handle h, FonteId fonte, Cnpj cnpj, Ambiente ambiente,
                           EntradaLedger entrada, Instant recebidoEm, Long tentativaId) {
        return h.createUpdate("""
                        insert into ledger_nsu (fonte, cnpj_consultado, ambiente, nsu, status, schema_doc,
                                               blob_ref, sha256, recebido_em, tentativa_id)
                        values (:fonte, :cnpj, :ambiente, :nsu, :status, :schema,
                                :blobRef, :sha256, :recebidoEm, :tentativaId)
                        on conflict (fonte, cnpj_consultado, ambiente, nsu) do nothing
                        """)
                .bind("fonte", fonte.id())
                .bind("cnpj", cnpj.valor())
                .bind("ambiente", ambiente.name())
                .bind("nsu", entrada.nsu().valor())
                .bind("status", entrada.status().name())
                .bind("schema", entrada.schema().orElse(null))
                .bind("blobRef", entrada.blob().map(b -> b.chave()).orElse(null))
                .bind("sha256", entrada.blob().map(b -> b.sha256()).orElse(null))
                .bind("recebidoEm", Timestamp.from(recebidoEm))
                .bind("tentativaId", tentativaId)
                .execute() == 1;
    }
}
