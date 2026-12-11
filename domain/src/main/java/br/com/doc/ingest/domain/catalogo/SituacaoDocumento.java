package br.com.doc.ingest.domain.catalogo;

/**
 * Situação de um documento. A ordem declarada importa: a situação não regride na fusão (DA-27).
 * {@code SO_CHAVE} é a nota conhecida só pela chave (evento de saída sem XML, ADR-032; DA-103).
 */
public enum SituacaoDocumento {
    SO_CHAVE,
    SO_RESUMO,
    AUTORIZADA,
    CANCELADA,
    DENEGADA
}
