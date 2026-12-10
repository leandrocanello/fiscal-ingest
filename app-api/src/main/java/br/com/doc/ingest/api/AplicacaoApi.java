package br.com.doc.ingest.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Ponto de entrada da API (recebimento push; entrega na Fase 6). */
@SpringBootApplication
public class AplicacaoApi {

    public static void main(String[] args) {
        SpringApplication.run(AplicacaoApi.class, args);
    }
}
