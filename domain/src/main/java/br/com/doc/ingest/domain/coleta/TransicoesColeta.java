package br.com.doc.ingest.domain.coleta;

/**
 * Porta: muda o {@link EstadoColeta} de uma chave com auditoria (CLAUDE.md §6.6). Só o estado muda: cursor,
 * versão, lease e bloqueio ficam intactos (inv. 1 e 2). Condicional ao estado esperado ({@code de}).
 */
public interface TransicoesColeta {

    /** @throws IllegalArgumentException se o motivo for vazio */
    ResultadoTransicao transicionar(ChaveColeta chave, EstadoColeta de, EstadoColeta para, String motivo, Ator ator);
}
