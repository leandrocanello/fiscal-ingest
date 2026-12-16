package br.com.doc.ingest.domain.ledger;

import java.time.Duration;
import java.util.Objects;

/**
 * Regras da recuperação automática de buracos por consNSU (E3-S11, decisões D2, D4 e D5).
 *
 * @param ligada               chave liga/desliga; desligada por padrão até o smoke de homologação (D5)
 * @param porCnpjPorHora       orçamento de pontuais (consNSU + consChNFe) por CNPJ consultado por hora (D2)
 * @param globalPorHora        teto de pontuais por ambiente por hora, entre todos os CNPJs (D2)
 * @param intervaloEntreVazios espera mínima para repetir um NSU que respondeu Vazio (D4)
 * @param maxVazios            quantidade de Vazios que deixa o NSU "esgotado" para decisão humana (D4)
 */
public record PoliticaRecuperacao(boolean ligada, int porCnpjPorHora, int globalPorHora,
                                  Duration intervaloEntreVazios, int maxVazios) {

    /** Valores das decisões D2/D4, desligada (D5). */
    public static final PoliticaRecuperacao PADRAO =
            new PoliticaRecuperacao(false, 10, 20, Duration.ofHours(24), 3);

    public PoliticaRecuperacao {
        Objects.requireNonNull(intervaloEntreVazios, "intervaloEntreVazios");
        if (porCnpjPorHora < 0 || globalPorHora < 0) {
            throw new IllegalArgumentException("orçamento negativo");
        }
        if (intervaloEntreVazios.isNegative()) {
            throw new IllegalArgumentException("intervaloEntreVazios negativo");
        }
        if (maxVazios < 1) {
            throw new IllegalArgumentException("maxVazios deve ser >= 1");
        }
    }

    public PoliticaRecuperacao comLigada(boolean valor) {
        return new PoliticaRecuperacao(valor, porCnpjPorHora, globalPorHora, intervaloEntreVazios, maxVazios);
    }
}
