package br.com.doc.ingest.domain.push;

import java.time.Instant;
import java.util.Objects;

/** Resultado da emissão: o código é mostrado uma vez ao tenant e não aparece no {@code toString} (inv. 13). */
public record CodigoEmitido(long agenteId, CodigoAtivacao codigo, Instant expiraEm) {

    public CodigoEmitido {
        Objects.requireNonNull(codigo, "codigo");
        Objects.requireNonNull(expiraEm, "expiraEm");
    }
}
