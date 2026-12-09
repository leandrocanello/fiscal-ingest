package br.com.doc.ingest.worker.coleta;

import br.com.doc.ingest.domain.model.Nsu;

/** Desfecho de {@link ColetorDeCnpj#coletar}: o que aconteceu com o CNPJ neste ciclo. */
public sealed interface ResultadoColeta {

    /** Chegou ao fim das páginas; lease liberado com a pausa padrão. */
    record Concluida(int paginas, int documentos) implements ResultadoColeta { }

    /** Parou no máximo de páginas com mais por buscar; reagendado para já. */
    record LimiteDePaginas(int paginas, int documentos) implements ResultadoColeta { }

    /** Documento sem blob gravado (inv. 5): nada foi confirmado. */
    record FalhaGravacao(Nsu nsu) implements ResultadoColeta { }

    /** O lease não é mais deste dono: outro worker assumiu; nada foi consultado. */
    record PerdeuLease() implements ResultadoColeta { }
}
