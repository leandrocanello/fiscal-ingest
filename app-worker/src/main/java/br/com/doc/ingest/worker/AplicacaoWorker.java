package br.com.doc.ingest.worker;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Ponto de entrada do worker (fetcher + processor, §19; ADR-027). A composição fica em {@code worker.config};
 * as migrations não rodam aqui (DA-93).
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class AplicacaoWorker {

    public static void main(String[] args) {
        SpringApplication.run(AplicacaoWorker.class, args);
    }
}
