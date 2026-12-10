package br.com.doc.ingest.api.ingestao;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Limites da porta push (DA-73), em {@code ingestao.*}.
 *
 * @param limiteBytes tamanho máximo do corpo do {@code POST /v1/ingestao/arquivos}; padrão 50 MiB
 */
@ConfigurationProperties(prefix = "ingestao")
public record PropriedadesIngestao(@DefaultValue("52428800") long limiteBytes) {

    public PropriedadesIngestao {
        if (limiteBytes <= 0 || limiteBytes > Integer.MAX_VALUE - 9L) {
            throw new IllegalArgumentException("ingestao.limite-bytes fora do intervalo: " + limiteBytes);
        }
    }
}
