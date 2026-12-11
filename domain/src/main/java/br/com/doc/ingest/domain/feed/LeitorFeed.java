package br.com.doc.ingest.domain.feed;

/**
 * Porta de leitura do feed de um tenant (§11.2, §11.3). Sem filtro por integrador/empresa autorizada
 * (invariante 12, E5-S06).
 */
public interface LeitorFeed {

    /** Maior página aceita ({@code limite} de 1 a 500, §11.2). */
    int LIMITE_MAXIMO = 500;

    /**
     * @param tenantId tenant dono dos itens
     * @param desde    devolve só itens com {@code seq > desde} (0 = desde o começo)
     * @param limite   máximo de itens, de 1 a {@value #LIMITE_MAXIMO}
     * @throws IllegalArgumentException se {@code desde} for negativo ou o limite estiver fora da faixa
     */
    PaginaFeed lerDesde(long tenantId, long desde, int limite);
}
