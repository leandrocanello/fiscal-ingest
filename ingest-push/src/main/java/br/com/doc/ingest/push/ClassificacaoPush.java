package br.com.doc.ingest.push;

import java.util.Objects;

/** Resultado da classificação de um XML recebido por push. Nunca contém trecho do conteúdo. */
public sealed interface ClassificacaoPush {

    /** Raiz reconhecida; {@code schema} no formato do {@code docZip} (ex.: {@code procNFe_v4.00}). */
    record Classificado(RaizPush raiz, String schema) implements ClassificacaoPush {
        public Classificado {
            Objects.requireNonNull(raiz, "raiz");
            Objects.requireNonNull(schema, "schema");
        }
    }

    /** XML recusado por segurança ou sintaxe. */
    record Rejeitado(MotivoRejeicaoPush motivo) implements ClassificacaoPush {
        public Rejeitado {
            Objects.requireNonNull(motivo, "motivo");
        }
    }

    /** XML bem formado, mas com raiz que a plataforma não conhece (só o nome local, até 64 caracteres). */
    record Desconhecido(String nomeDaRaiz) implements ClassificacaoPush {
        public Desconhecido {
            Objects.requireNonNull(nomeDaRaiz, "nomeDaRaiz");
        }
    }
}
