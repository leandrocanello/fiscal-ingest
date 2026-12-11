package br.com.doc.ingest.domain.push;

/**
 * Porta dos resultados do processamento de um recebimento push ({@code recebimento_resultado},
 * append-only; DA-71). Por ora só a rejeição; {@code ACEITO}/{@code DUPLICADO} entram na E5-S03.
 */
public interface ResultadosRecebimento {

    /**
     * Grava a rejeição. Idempotente por recebimento: reprocessar a mesma mensagem não cria outra linha.
     *
     * @return {@code true} se gravou; {@code false} se o recebimento já tinha rejeição
     */
    boolean rejeitar(RejeicaoRecebimento rejeicao);
}
