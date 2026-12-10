package br.com.doc.ingest.domain.cofre;

/**
 * O repositório de certificados não conseguiu concluir a operação; a transação foi desfeita.
 * Traz só um código técnico, <b>sem causa</b>: o texto original pode conter fingerprint, referências de blob
 * ou binds do SQL (inv. 13, DA-35).
 */
public class FalhaRepositorioCertificadosException extends RuntimeException {

    private final String codigo;

    /** @param codigo código da falha na implementação da porta (no Postgres, o SQLState) */
    public FalhaRepositorioCertificadosException(String codigo) {
        super("Falha no repositório de certificados: codigo=" + codigo);
        this.codigo = codigo;
    }

    public String codigo() {
        return codigo;
    }
}
