package br.com.doc.ingest.domain.feed;

import java.util.List;
import java.util.Objects;

/**
 * Página do feed. {@code proximoDesde} é o {@code seq} do último item lido ou, se a página veio vazia,
 * o próprio {@code desde} pedido: o leitor sempre continua de onde parou, sem pular nem voltar.
 *
 * @param itens        itens em ordem estritamente crescente de {@code seq}
 * @param proximoDesde valor a passar como {@code desde} na próxima leitura
 */
public record PaginaFeed(List<ItemFeed> itens, long proximoDesde) {

    public PaginaFeed {
        itens = List.copyOf(Objects.requireNonNull(itens, "itens"));
        if (proximoDesde < 0) {
            throw new IllegalArgumentException("proximoDesde não pode ser negativo");
        }
    }
}
