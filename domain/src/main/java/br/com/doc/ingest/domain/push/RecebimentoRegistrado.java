package br.com.doc.ingest.domain.push;

import br.com.doc.ingest.domain.blob.BlobRef;

import java.time.Instant;

/**
 * Recebimento gravado. {@code novo=false} quando o mesmo sha256 já tinha sido recebido pelo tenant: o
 * reenvio devolve o existente (§6.4, resposta 200 idêntica) e não gera outra mensagem no outbox.
 */
public record RecebimentoRegistrado(long id, long tenantId, CanalRecebimento canal, BlobRef blob,
                                    long tamanho, Instant recebidoEm, boolean novo) {
}
