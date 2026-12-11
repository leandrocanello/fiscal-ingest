package br.com.doc.ingest.worker.push;

import java.util.List;
import java.util.Objects;

/** Resultado de {@link ProcessadorRecebimento#processar}. */
public sealed interface ResultadoProcessamentoPush {

    /** Todos os itens passaram pelo parser seguro; nada foi gravado: a E5-S03 continua daqui. */
    record Classificado(long tenantId, long recebimentoId, List<ItemClassificado> itens)
            implements ResultadoProcessamentoPush {
        public Classificado {
            itens = List.copyOf(itens);
        }
    }

    /** Recebimento marcado {@code REJEITADO}; o motivo é um código, nunca trecho do conteúdo (inv. 13). */
    record Rejeitado(String motivo) implements ResultadoProcessamentoPush {
        public Rejeitado {
            Objects.requireNonNull(motivo, "motivo");
        }
    }
}
