package br.com.doc.ingest.worker.config;

import br.com.doc.ingest.worker.coleta.PoliticaColeta;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.UUID;

/**
 * Parâmetros do laço do worker, em {@code fiscal.worker.*}, todos com padrão.
 *
 * @param id           dono do lease no claim; padrão {@code worker-<aleatório>} (único por processo)
 * @param lease        duração do lease no claim e em cada renovação
 * @param tamanhoClaim quantos CNPJs reivindicar por ciclo
 * @param fixedDelay   intervalo entre o fim de um ciclo e o início do próximo
 * @param coleta       demais parâmetros do {@link PoliticaColeta}
 */
@ConfigurationProperties(prefix = "fiscal.worker")
public record PropriedadesWorker(String id,
                                 @DefaultValue("5m") Duration lease,
                                 @DefaultValue("10") int tamanhoClaim,
                                 @DefaultValue("30s") Duration fixedDelay,
                                 @DefaultValue Coleta coleta) {

    /** Parâmetros do coletor (§6.7). */
    public record Coleta(@DefaultValue("5m") Duration pausaPadrao,
                         @DefaultValue("1h") Duration janelaVazio,
                         @DefaultValue("20") int maxPaginas,
                         @DefaultValue("5m") Duration pausaFalha) {
    }

    public PropriedadesWorker {
        if (id == null || id.isBlank()) {
            id = "worker-" + UUID.randomUUID();
        }
        if (tamanhoClaim <= 0) {
            throw new IllegalArgumentException("fiscal.worker.tamanho-claim deve ser positivo: " + tamanhoClaim);
        }
        if (fixedDelay.isZero() || fixedDelay.isNegative()) {
            throw new IllegalArgumentException("fiscal.worker.fixed-delay deve ser positivo: " + fixedDelay);
        }
        politica(lease, coleta);
    }

    public PoliticaColeta politicaColeta() {
        return politica(lease, coleta);
    }

    private static PoliticaColeta politica(Duration lease, Coleta c) {
        return new PoliticaColeta(c.pausaPadrao(), c.janelaVazio(), lease, c.maxPaginas(), c.pausaFalha());
    }
}
