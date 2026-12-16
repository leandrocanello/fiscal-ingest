package br.com.doc.ingest.domain.ledger;

import br.com.doc.ingest.domain.model.Nsu;

import java.util.Objects;

/**
 * Faixa fechada de NSUs {@code [de, ate]}; usada para descrever buracos do ledger sem expandi-los.
 */
public record FaixaNsu(Nsu de, Nsu ate) {

    public FaixaNsu {
        Objects.requireNonNull(de, "de");
        Objects.requireNonNull(ate, "ate");
        if (de.ehMaiorQue(ate)) {
            throw new IllegalArgumentException("faixa invertida: " + de + " > " + ate);
        }
    }

    /** Quantidade de NSUs na faixa. */
    public long tamanho() {
        return ate.valor() - de.valor() + 1;
    }
}
