package br.com.doc.ingest.cli;

/** Um subcomando da CLI. Devolve o código de saída (0 ok, 1 falha de execução, 2 uso incorreto). */
@FunctionalInterface
public interface Comando {
    int executar(Argumentos argumentos);
}
