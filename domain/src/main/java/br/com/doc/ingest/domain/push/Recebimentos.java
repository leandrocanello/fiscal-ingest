package br.com.doc.ingest.domain.push;

/** Porta de persistência dos recebimentos push (§6.4 passo 3; §8 bloco "Recebimento push"). */
public interface Recebimentos {

    /** Tópico do outbox gravado junto com cada recebimento novo (§8.2). */
    String TOPICO = "push.recebidos";

    /**
     * Grava o recebimento e a mensagem {@value #TOPICO} na mesma transação. Idempotente por
     * {@code (tenant, sha256)}: se já existe, devolve o existente com {@code novo=false} e não publica de novo.
     *
     * @throws FalhaRecebimentoException se a transação falhar (nada foi gravado)
     */
    RecebimentoRegistrado registrar(NovoRecebimento pedido);
}
