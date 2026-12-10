package br.com.doc.ingest.push;

import java.util.Objects;

/**
 * Um arquivo a classificar: o próprio corpo recebido ou uma entrada de ZIP. Os bytes não são
 * copiados (podem chegar a dezenas de MiB); quem recebe não deve alterá-los. O {@code toString}
 * não mostra o conteúdo (inv. 13).
 */
public record ItemPush(String nome, byte[] bytes) {

    public ItemPush {
        Objects.requireNonNull(nome, "nome");
        Objects.requireNonNull(bytes, "bytes");
    }

    @Override
    public String toString() {
        return "ItemPush[nome=" + nome + ", tamanho=" + bytes.length + "]";
    }
}
