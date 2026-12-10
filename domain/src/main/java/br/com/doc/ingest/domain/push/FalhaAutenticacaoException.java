package br.com.doc.ingest.domain.push;

/**
 * A autenticação não pôde ser feita (ex.: banco fora). Só um código técnico, <b>sem causa</b>: o texto
 * original pode trazer o hash ou outros binds (inv. 13).
 */
public class FalhaAutenticacaoException extends RuntimeException {

    private final String codigo;

    public FalhaAutenticacaoException(String codigo) {
        super("Falha ao autenticar origem push: codigo=" + codigo);
        this.codigo = codigo;
    }

    public String codigo() {
        return codigo;
    }
}
