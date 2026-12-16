package br.com.doc.ingest.domain.ledger;

/**
 * Tipo de consulta feita à fonte e registrada no {@code ledger_tentativa}.
 * {@link #CONS_NSU} e {@link #CONS_CHAVE} são as consultas pontuais, que dividem o mesmo orçamento (D2, E3-S11).
 */
public enum TipoConsulta {
    /** Lote por {@code ultNSU} (distNSU). */
    DISTRIBUICAO,
    /** NSU específico (consNSU). */
    CONS_NSU,
    /** Chave de acesso (consChNFe). */
    CONS_CHAVE;

    public boolean ehPontual() {
        return this != DISTRIBUICAO;
    }
}
