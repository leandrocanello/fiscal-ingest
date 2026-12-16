package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.ledger.Tentativa;
import br.com.doc.ingest.domain.model.Nsu;
import org.jdbi.v3.core.Handle;

import java.sql.Timestamp;

/**
 * Insert do {@code ledger_tentativa}, compartilhado pelo registro de tentativas e (próximos passos da E3-S11)
 * pelo registro atômico da recuperação. {@code cstat_bruto} nunca é preenchido pelo core (inv. 4).
 */
final class TentativaSql {

    private TentativaSql() {
    }

    static long inserir(Handle h, Tentativa t) {
        return h.createUpdate("""
                        insert into ledger_tentativa (fonte, cnpj_consultado, ambiente, tipo, iniciada_em,
                                                      cursor_in, cursor_out, nsu_pedido, desfecho, qtd_docs,
                                                      duracao_ms, worker_id)
                        values (:fonte, :cnpj, :ambiente, :tipo, :iniciadaEm, :cursorIn, :cursorOut, :nsuPedido,
                                :desfecho, :qtdDocs, :duracaoMs, :workerId)
                        """)
                .bind("fonte", t.chave().fonte().id())
                .bind("cnpj", t.chave().cnpj().valor())
                .bind("ambiente", t.chave().ambiente().name())
                .bind("tipo", t.tipo().name())
                .bind("iniciadaEm", Timestamp.from(t.iniciadaEm()))
                .bind("cursorIn", t.cursorIn().orElse(null))
                .bind("cursorOut", t.cursorOut().orElse(null))
                .bind("nsuPedido", t.nsuPedido().map(Nsu::valor).orElse(null))
                .bind("desfecho", t.desfecho())
                .bind("qtdDocs", t.qtdDocs())
                .bind("duracaoMs", t.duracaoMs())
                .bind("workerId", t.workerId())
                .executeAndReturnGeneratedKeys("id")
                .mapTo(Long.class)
                .one();
    }
}
