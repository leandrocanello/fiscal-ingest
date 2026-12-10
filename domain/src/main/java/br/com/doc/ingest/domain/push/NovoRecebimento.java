package br.com.doc.ingest.domain.push;

import br.com.doc.ingest.domain.blob.BlobRef;

import java.time.Instant;
import java.util.Objects;

/**
 * Pedido de registro de um arquivo recebido por push, depois de o bruto já estar no blob store (inv. 5).
 * Só metadado e {@link BlobRef}: nunca os bytes. {@code toString} omite nome e caminho de origem, que
 * podem ter dado pessoal (inv. 13).
 *
 * @param agenteId obrigatório no canal {@code AGENTE} e proibido nos demais (mesmo check da V20)
 */
public record NovoRecebimento(long tenantId, CanalRecebimento canal, Long agenteId, BlobRef blob,
                              long tamanho, String nomeOriginal, String caminhoOrigem, Instant recebidoEm) {

    public static final int MAX_NOME_ORIGINAL = 255;
    public static final int MAX_CAMINHO_ORIGEM = 1024;

    public NovoRecebimento {
        if (tenantId <= 0) {
            throw new IllegalArgumentException("tenantId deve ser positivo");
        }
        Objects.requireNonNull(canal, "canal");
        Objects.requireNonNull(blob, "blob");
        Objects.requireNonNull(recebidoEm, "recebidoEm");
        if ((canal == CanalRecebimento.AGENTE) != (agenteId != null)) {
            throw new IllegalArgumentException("agenteId é obrigatório no canal AGENTE e proibido nos demais");
        }
        if (tamanho < 0) {
            throw new IllegalArgumentException("tamanho negativo");
        }
        if (nomeOriginal != null && nomeOriginal.length() > MAX_NOME_ORIGINAL) {
            throw new IllegalArgumentException("nomeOriginal acima de " + MAX_NOME_ORIGINAL + " caracteres");
        }
        if (caminhoOrigem != null && caminhoOrigem.length() > MAX_CAMINHO_ORIGEM) {
            throw new IllegalArgumentException("caminhoOrigem acima de " + MAX_CAMINHO_ORIGEM + " caracteres");
        }
    }

    @Override
    public String toString() {
        return "NovoRecebimento[tenantId=" + tenantId + ", canal=" + canal + ", agenteId=" + agenteId
                + ", blob=" + blob + ", tamanho=" + tamanho + ", recebidoEm=" + recebidoEm + "]";
    }
}
