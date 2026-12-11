package br.com.doc.ingest.cli;

import java.io.PrintStream;
import java.util.function.Supplier;

/** {@code preparar}: banco (migrations + login do worker) e depois o bucket S3. Para no primeiro que falhar. */
final class ComandoPreparar implements Comando {

    private final Supplier<PrepararBanco> banco;
    private final Supplier<PrepararBucket> bucket;
    private final PrintStream saida;

    ComandoPreparar(Supplier<PrepararBanco> banco, Supplier<PrepararBucket> bucket, PrintStream saida) {
        this.banco = banco;
        this.bucket = bucket;
        this.saida = saida;
    }

    @Override
    public int executar(Argumentos argumentos) {
        int codigo = banco.get().executar();
        if (codigo != 0) {
            return codigo;
        }
        codigo = bucket.get().executar();
        if (codigo == 0) {
            saida.println("Preparo concluído");
        }
        return codigo;
    }
}
