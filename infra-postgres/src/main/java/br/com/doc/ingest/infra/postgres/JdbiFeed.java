package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.feed.ItemFeed;
import br.com.doc.ingest.domain.feed.LeitorFeed;
import br.com.doc.ingest.domain.feed.PaginaFeed;
import br.com.doc.ingest.domain.feed.TipoMudanca;
import org.jdbi.v3.core.Jdbi;

import java.sql.Timestamp;
import java.util.List;

/**
 * {@link LeitorFeed} em Postgres (V22): {@code seq > :desde order by seq limit :limite}, numa transação com o
 * tenant fixado ({@link TransacaoPorTenant}), então a RLS só deixa ver os itens do tenant. Como o
 * {@link SequenciadorFeed} só confirma um {@code seq} depois do anterior, ler em ordem a partir do último visto
 * nunca pula item (invariante 11). Sem filtro por integrador (E5-S06).
 */
public final class JdbiFeed implements LeitorFeed {

    private final TransacaoPorTenant transacao;

    public JdbiFeed(Jdbi jdbi) {
        this.transacao = new TransacaoPorTenant(jdbi);
    }

    @Override
    public PaginaFeed lerDesde(long tenantId, long desde, int limite) {
        if (desde < 0) {
            throw new IllegalArgumentException("desde não pode ser negativo");
        }
        if (limite < 1 || limite > LIMITE_MAXIMO) {
            throw new IllegalArgumentException("limite deve estar entre 1 e " + LIMITE_MAXIMO);
        }
        List<ItemFeed> itens = transacao.emTransacao(tenantId, h -> h.createQuery("""
                        select seq, empresa_id, documento_id, tipo_mudanca, ocorrido_em
                        from feed
                        where tenant_id = :tenant and seq > :desde
                        order by seq
                        limit :limite
                        """)
                .bind("tenant", tenantId)
                .bind("desde", desde)
                .bind("limite", limite)
                .map((rs, ctx) -> new ItemFeed(
                        rs.getLong("seq"),
                        rs.getLong("empresa_id"),
                        rs.getLong("documento_id"),
                        TipoMudanca.valueOf(rs.getString("tipo_mudanca")),
                        rs.getObject("ocorrido_em", Timestamp.class).toInstant()))
                .list());
        long proximo = itens.isEmpty() ? desde : itens.get(itens.size() - 1).seq();
        return new PaginaFeed(itens, proximo);
    }
}
