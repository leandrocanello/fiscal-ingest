package br.com.doc.ingest.domain.catalogo;

import java.util.Optional;

/**
 * Porta de leitura: notas de SAÍDA de uma empresa que o catálogo conhece só pela chave, sem XML
 * completo confiável (ADR-032, DA-104). Alimenta a busca dirigida do agente (E5-S09).
 */
public interface ConsultaChavesSaidaSemXml {

    /**
     * Lista em ordem crescente de {@code documentoId}, a partir do cursor (exclusivo).
     *
     * @param limite tamanho da página, de 1 a {@value PaginaChavesSaida#LIMITE_MAXIMO}
     * @throws IllegalArgumentException se o limite estiver fora da faixa
     * @throws FalhaCatalogoException   se a leitura falhar
     */
    PaginaChavesSaida listar(long tenantId, long empresaId, Optional<Long> aposDocumentoId, int limite);

    /**
     * Total de chaves que {@link #listar} devolveria percorrendo todas as páginas.
     *
     * @throws FalhaCatalogoException se a leitura falhar
     */
    long contar(long tenantId, long empresaId);
}
