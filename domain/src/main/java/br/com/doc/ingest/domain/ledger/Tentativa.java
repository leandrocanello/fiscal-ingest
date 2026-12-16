package br.com.doc.ingest.domain.ledger;

import br.com.doc.ingest.domain.adapter.Desfecho;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.model.Nsu;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Uma consulta feita à fonte, como fica na trilha append-only do {@code ledger_tentativa}.
 * O {@code desfecho} é o nome da variante de {@code Desfecho} (inv. 4: nenhum {@code cStat} no core).
 * Não carrega XML nem {@code BlobRef} (inv. 3).
 */
public record Tentativa(ChaveColeta chave,
                        TipoConsulta tipo,
                        Instant iniciadaEm,
                        Optional<String> cursorIn,
                        Optional<String> cursorOut,
                        Optional<Nsu> nsuPedido,
                        String desfecho,
                        int qtdDocs,
                        long duracaoMs,
                        String workerId) {

    public Tentativa {
        Objects.requireNonNull(chave, "chave");
        Objects.requireNonNull(tipo, "tipo");
        Objects.requireNonNull(iniciadaEm, "iniciadaEm");
        Objects.requireNonNull(cursorIn, "cursorIn");
        Objects.requireNonNull(cursorOut, "cursorOut");
        Objects.requireNonNull(nsuPedido, "nsuPedido");
        Objects.requireNonNull(desfecho, "desfecho");
        Objects.requireNonNull(workerId, "workerId");
        if (desfecho.isBlank()) {
            throw new IllegalArgumentException("desfecho vazio");
        }
        if (qtdDocs < 0) {
            throw new IllegalArgumentException("qtdDocs negativo: " + qtdDocs);
        }
        if (duracaoMs < 0) {
            throw new IllegalArgumentException("duracaoMs negativo: " + duracaoMs);
        }
        if (tipo == TipoConsulta.CONS_NSU && nsuPedido.isEmpty()) {
            throw new IllegalArgumentException("consulta CONS_NSU exige o NSU pedido");
        }
    }

    /** Nome gravado para o desfecho: só o nome da variante, sem motivo nem código bruto (inv. 4 e 13). */
    public static String nomeDe(Desfecho desfecho) {
        return desfecho.getClass().getSimpleName();
    }
}
