package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import br.com.doc.ingest.domain.push.CanalRecebimento;
import br.com.doc.ingest.domain.push.FalhaRecebimentoException;
import br.com.doc.ingest.domain.push.NovoRecebimento;
import br.com.doc.ingest.domain.push.RecebimentoRegistrado;
import br.com.doc.ingest.domain.push.Recebimentos;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.JdbiException;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Optional;

/**
 * {@link Recebimentos} em Postgres (V20). Recebimento + mensagem {@code push.recebidos} numa transação com o
 * tenant fixado (RLS). Concorrência pelo {@code unique (tenant_id, sha256)}: o {@code on conflict do nothing}
 * espera a transação concorrente; quem perde lê a linha já confirmada e não publica (DA-75).
 */
public final class JdbiRecebimentos implements Recebimentos {

    static final int VERSAO_SCHEMA = 1;

    private final TransacaoPorTenant transacao;

    public JdbiRecebimentos(TransacaoPorTenant transacao) {
        this.transacao = transacao;
    }

    @Override
    public RecebimentoRegistrado registrar(NovoRecebimento pedido) {
        try {
            return transacao.emTransacao(pedido.tenantId(), h -> {
                Optional<Long> novoId = inserir(h, pedido);
                if (novoId.isEmpty()) {
                    return existente(h, pedido.tenantId(), pedido.blob().sha256());
                }
                RecebimentoRegistrado r = new RecebimentoRegistrado(novoId.get(), pedido.tenantId(), pedido.canal(),
                        pedido.blob(), pedido.tamanho(), pedido.recebidoEm(), true);
                OutboxSql.inserir(h, mensagem(r), pedido.recebidoEm());
                return r;
            });
        } catch (JdbiException e) {
            // Sem causa: o texto do JDBI traz os binds (nome e caminho de origem) — inv. 13.
            throw new FalhaRecebimentoException(sqlState(e));
        }
    }

    private static Optional<Long> inserir(Handle h, NovoRecebimento p) {
        return h.createQuery("""
                        insert into recebimento (tenant_id, canal, agente_id, sha256, blob_ref, nome_original,
                                                 caminho_origem, tamanho, recebido_em)
                        values (:tenant, :canal, :agente, :sha256, :blobRef, :nome, :caminho, :tamanho, :recebidoEm)
                        on conflict (tenant_id, sha256) do nothing
                        returning id
                        """)
                .bind("tenant", p.tenantId())
                .bind("canal", p.canal().name())
                .bind("agente", p.agenteId())
                .bind("sha256", p.blob().sha256())
                .bind("blobRef", p.blob().chave())
                .bind("nome", p.nomeOriginal())
                .bind("caminho", p.caminhoOrigem())
                .bind("tamanho", p.tamanho())
                .bind("recebidoEm", Timestamp.from(p.recebidoEm()))
                .mapTo(Long.class)
                .findOne();
    }

    private static RecebimentoRegistrado existente(Handle h, long tenantId, String sha256) {
        return h.createQuery("""
                        select id, canal, blob_ref, sha256, tamanho, recebido_em
                        from recebimento where tenant_id = :tenant and sha256 = :sha256
                        """)
                .bind("tenant", tenantId)
                .bind("sha256", sha256)
                .map((rs, ctx) -> new RecebimentoRegistrado(rs.getLong("id"), tenantId,
                        CanalRecebimento.valueOf(rs.getString("canal")),
                        new BlobRef(rs.getString("blob_ref"), rs.getString("sha256")),
                        rs.getLong("tamanho"), rs.getTimestamp("recebido_em").toInstant(), false))
                .one();
    }

    /** Payload só com metadado e {@code BlobRef} (inv. 3); nada de nome ou caminho de origem. */
    static MensagemOutbox mensagem(RecebimentoRegistrado r) {
        String payload = "{\"recebimento_id\":" + r.id()
                + ",\"tenant_id\":" + r.tenantId()
                + ",\"canal\":\"" + r.canal().name() + "\""
                + ",\"sha256\":\"" + r.blob().sha256() + "\""
                + ",\"blob_chave\":\"" + json(r.blob().chave()) + "\"}";
        return new MensagemOutbox(TOPICO, Long.toString(r.tenantId()), VERSAO_SCHEMA,
                "recebimento:" + r.id(), payload);
    }

    private static String json(String texto) {
        var sb = new StringBuilder(texto.length());
        for (char c : texto.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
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
