package br.com.doc.ingest.domain.catalogo;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Uma página da consulta "chaves de saída sem XML", paginada por cursor (keyset em {@code documentoId},
 * nunca offset — §11.2).
 *
 * @param itens       itens em ordem crescente de {@code documentoId}
 * @param proximoApos cursor para a próxima página; vazio quando não há mais
 */
public record PaginaChavesSaida(List<ChaveSaidaSemXml> itens, Optional<Long> proximoApos) {

    /** Maior página aceita pela consulta. */
    public static final int LIMITE_MAXIMO = 500;

    public PaginaChavesSaida {
        Objects.requireNonNull(itens, "itens");
        Objects.requireNonNull(proximoApos, "proximoApos");
        itens = List.copyOf(itens);
    }

    /**
     * Confere o tamanho de página pedido.
     *
     * @throws IllegalArgumentException se fora de 1..{@value #LIMITE_MAXIMO}
     */
    public static void validarLimite(int limite) {
        if (limite < 1 || limite > LIMITE_MAXIMO) {
            throw new IllegalArgumentException("limite deve estar entre 1 e " + LIMITE_MAXIMO);
        }
    }
}
