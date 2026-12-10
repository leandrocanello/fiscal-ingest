package br.com.doc.ingest.domain.consentimento;

/**
 * O repositório de consentimentos não conseguiu concluir a operação; a transação foi desfeita.
 * Traz só um código técnico, <b>sem causa</b>: o texto original pode conter dados (inv. 13).
 */
public class FalhaConsentimentoException extends RuntimeException {

    private final String codigo;

    /** @param codigo código da falha na implementação da porta (no Postgres, o SQLState) */
    public FalhaConsentimentoException(String codigo) {
        super("Falha no consentimento: codigo=" + codigo);
        this.codigo = codigo;
    }

    public String codigo() {
        return codigo;
    }
}
