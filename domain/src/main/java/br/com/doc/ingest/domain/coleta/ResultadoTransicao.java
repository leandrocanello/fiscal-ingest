package br.com.doc.ingest.domain.coleta;

import java.util.Optional;

/** Desfecho de {@link TransicoesColeta#transicionar}. Fora de {@link Aplicada}, nada foi gravado. */
public sealed interface ResultadoTransicao {

    /** Estado e linha de auditoria gravados. */
    record Aplicada(EstadoColeta de, EstadoColeta para) implements ResultadoTransicao { }

    /** A matriz ({@link MaquinaEstadosColeta}) não permite esse par para esse ator. */
    record Recusada(EstadoColeta de, EstadoColeta para) implements ResultadoTransicao { }

    /** O estado gravado já não era o esperado (ou a chave não existe: {@code atual} vazio). */
    record Conflito(Optional<EstadoColeta> atual) implements ResultadoTransicao {
        public Conflito(EstadoColeta atual) {
            this(Optional.of(atual));
        }
    }

    /** {@code de == para}: nada a fazer, nada auditado. */
    record SemMudanca() implements ResultadoTransicao { }
}
