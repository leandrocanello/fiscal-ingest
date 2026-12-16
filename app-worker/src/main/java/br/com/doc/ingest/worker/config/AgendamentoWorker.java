package br.com.doc.ingest.worker.config;

import br.com.doc.ingest.worker.laco.LacoWorker;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.Objects;

/** Bean fino que dispara o {@link LacoWorker} a cada {@code fiscal.worker.fixed-delay} (ADR-027). */
public class AgendamentoWorker {

    private final LacoWorker laco;

    public AgendamentoWorker(LacoWorker laco) {
        this.laco = Objects.requireNonNull(laco, "laco");
    }

    @Scheduled(fixedDelayString = "${fiscal.worker.fixed-delay}")
    public void tick() {
        laco.ciclo();
    }
}
