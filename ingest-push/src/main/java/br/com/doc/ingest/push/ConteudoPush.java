package br.com.doc.ingest.push;

import java.util.List;
import java.util.Objects;

/** Resultado da abertura de um corpo push: os itens a classificar ou a rejeição do pacote inteiro. */
public sealed interface ConteudoPush {

    record Itens(List<ItemPush> itens) implements ConteudoPush {
        public Itens {
            itens = List.copyOf(itens);
        }
    }

    record Rejeitado(MotivoRejeicaoPush motivo) implements ConteudoPush {
        public Rejeitado {
            Objects.requireNonNull(motivo, "motivo");
        }
    }
}
