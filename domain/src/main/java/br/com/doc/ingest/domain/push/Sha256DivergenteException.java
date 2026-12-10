package br.com.doc.ingest.domain.push;

/**
 * O {@code sha256} declarado pelo cliente não bate com o corpo recebido; nada foi gravado. A mensagem não
 * traz hashes nem conteúdo (inv. 13).
 */
public class Sha256DivergenteException extends RuntimeException {

    public Sha256DivergenteException() {
        super("sha256 declarado diverge do conteúdo recebido");
    }
}
