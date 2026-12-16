package br.com.doc.ingest.domain.push;

/**
 * O ciclo de vida do agente (emissão, ativação, revogação) não pôde ser gravado (ex.: banco fora, empresa de
 * outro tenant). Só um código técnico, <b>sem causa</b>: o texto original pode trazer hashes ou outros binds
 * (inv. 13).
 */
public class FalhaAtivacaoException extends RuntimeException {

    private final String codigo;

    public FalhaAtivacaoException(String codigo) {
        super("Falha no ciclo de vida do agente: codigo=" + codigo);
        this.codigo = codigo;
    }

    public String codigo() {
        return codigo;
    }
}
