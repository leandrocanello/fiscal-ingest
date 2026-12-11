package br.com.doc.ingest.domain.push;

import java.time.Instant;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Rejeição de um recebimento push pelo processor (§6.4: "recebimento marcado REJEITADO, com motivo";
 * DA-71). O motivo é só um código (ex.: {@code XML_INSEGURO}), nunca texto livre: não ecoa conteúdo
 * (inv. 13; mesmo check da V20).
 */
public record RejeicaoRecebimento(long tenantId, long recebimentoId, String motivo, Instant ocorridoEm) {

    private static final Pattern CODIGO = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");

    public RejeicaoRecebimento {
        if (tenantId <= 0 || recebimentoId <= 0) {
            throw new IllegalArgumentException("tenantId e recebimentoId devem ser positivos");
        }
        Objects.requireNonNull(motivo, "motivo");
        if (!CODIGO.matcher(motivo).matches()) {
            throw new IllegalArgumentException("motivo deve ser um código em maiúsculas");
        }
        Objects.requireNonNull(ocorridoEm, "ocorridoEm");
    }
}
