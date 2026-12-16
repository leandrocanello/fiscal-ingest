package br.com.doc.ingest.api.agente;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Configuração da API do agente (E5-S09), em {@code agente.*}.
 *
 * @param validadeCodigo validade do código de ativação de uso único; padrão de 24h (DA-113)
 */
@ConfigurationProperties(prefix = "agente")
public record PropriedadesAgente(@DefaultValue("PT24H") Duration validadeCodigo) {

    public PropriedadesAgente {
        if (validadeCodigo == null || validadeCodigo.isZero() || validadeCodigo.isNegative()) {
            throw new IllegalArgumentException("agente.validade-codigo deve ser positiva");
        }
    }
}
