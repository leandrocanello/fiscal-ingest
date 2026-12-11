package br.com.doc.ingest.worker.push;

import br.com.doc.ingest.push.ItemPush;
import br.com.doc.ingest.push.RaizPush;

import java.util.Objects;

/**
 * Um arquivo recebido por push que passou pelo parser seguro, com a raiz reconhecida e o {@code schema}
 * equivalente ao do {@code docZip} (para o {@code ParserDfe} na E5-S03). O {@code toString} do item não
 * mostra o conteúdo (inv. 13).
 */
public record ItemClassificado(ItemPush item, RaizPush raiz, String schema) {

    public ItemClassificado {
        Objects.requireNonNull(item, "item");
        Objects.requireNonNull(raiz, "raiz");
        Objects.requireNonNull(schema, "schema");
    }
}
