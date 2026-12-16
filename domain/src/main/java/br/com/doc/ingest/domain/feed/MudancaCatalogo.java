package br.com.doc.ingest.domain.feed;

import java.time.Instant;
import java.util.Objects;

/**
 * Mudança do catálogo para uma empresa, a caminho do feed (tópico {@code catalogo.mudancas}, chave = empresa).
 * Só identificadores, tipo e instante: nada de XML nem texto livre (DA-76).
 *
 * @param tenantId    tenant dono do documento
 * @param empresaId   empresa afetada
 * @param documentoId documento canônico
 * @param arquivoId   arquivo cujo registro gerou a mudança
 * @param tipo        recebido (vínculo novo) ou atualizado
 * @param ocorridoEm  quando o catálogo registrou a mudança
 */
public record MudancaCatalogo(
        long tenantId, long empresaId, long documentoId, long arquivoId, TipoMudanca tipo, Instant ocorridoEm) {

    /** Tópico do outbox consumido pelo sequenciador do feed (§8.2). */
    public static final String TOPICO = "catalogo.mudancas";

    public MudancaCatalogo {
        positivo(tenantId, "tenantId");
        positivo(empresaId, "empresaId");
        positivo(documentoId, "documentoId");
        positivo(arquivoId, "arquivoId");
        Objects.requireNonNull(tipo, "tipo");
        Objects.requireNonNull(ocorridoEm, "ocorridoEm");
    }

    /** Chave estável da mudança: o mesmo arquivo, empresa e tipo dão sempre a mesma chave (DA-76). */
    public String chaveIdempotencia() {
        return "catalogo:" + arquivoId + ":" + empresaId + ":" + tipo.name();
    }

    private static void positivo(long valor, String nome) {
        if (valor <= 0) {
            throw new IllegalArgumentException(nome + " deve ser positivo");
        }
    }
}
