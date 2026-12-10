package br.com.doc.ingest.domain.push;

import java.util.Objects;

/**
 * Pedido de recebimento push vindo da borda HTTP (DA-75): só metadado, nunca os bytes (o corpo vai à parte
 * para o caso de uso). {@code toString} omite nome e caminho de origem, que podem ter dado pessoal (inv. 13).
 *
 * @param nomeOriginal    nome do arquivo na origem (opcional)
 * @param caminhoOrigem   caminho na máquina do agente (opcional)
 * @param sha256Declarado hash informado pelo cliente (opcional, hex; se divergir, o pedido é recusado)
 */
public record PedidoRecebimento(OrigemAutenticada origem, String nomeOriginal, String caminhoOrigem,
                                String sha256Declarado) {

    public PedidoRecebimento {
        Objects.requireNonNull(origem, "origem");
    }

    @Override
    public String toString() {
        return "PedidoRecebimento[origem=" + origem + ", sha256Declarado=" + sha256Declarado + "]";
    }
}
