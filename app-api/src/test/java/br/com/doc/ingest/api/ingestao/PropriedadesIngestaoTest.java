package br.com.doc.ingest.api.ingestao;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/** Limites da porta push (DA-73): padrão de 50 MiB, configurável por {@code ingestao.limite-bytes}. */
class PropriedadesIngestaoTest {

    @EnableConfigurationProperties(PropriedadesIngestao.class)
    static class Config {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Config.class);

    @Test
    void limitePadraoE50MiB() {
        runner.run(ctx -> assertThat(ctx.getBean(PropriedadesIngestao.class).limiteBytes())
                .isEqualTo(50L * 1024 * 1024));
    }

    @Test
    void limiteEConfiguravel() {
        runner.withPropertyValues("ingestao.limite-bytes=2048")
                .run(ctx -> assertThat(ctx.getBean(PropriedadesIngestao.class).limiteBytes()).isEqualTo(2048L));
    }

    @Test
    void limiteNaoPositivoERecusado() {
        runner.withPropertyValues("ingestao.limite-bytes=0")
                .run(ctx -> assertThat(ctx).hasFailed());
    }
}
