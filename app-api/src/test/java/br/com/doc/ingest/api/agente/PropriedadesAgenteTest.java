package br.com.doc.ingest.api.agente;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** Validade do código de ativação (DA-113): padrão de 24h, configurável e positiva. */
class PropriedadesAgenteTest {

    @EnableConfigurationProperties(PropriedadesAgente.class)
    static class Config {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Config.class);

    @Test
    void validadePadraoE24Horas() {
        runner.run(ctx -> assertThat(ctx.getBean(PropriedadesAgente.class).validadeCodigo())
                .isEqualTo(Duration.ofHours(24)));
    }

    @Test
    void validadeEConfiguravel() {
        runner.withPropertyValues("agente.validade-codigo=PT30M")
                .run(ctx -> assertThat(ctx.getBean(PropriedadesAgente.class).validadeCodigo())
                        .isEqualTo(Duration.ofMinutes(30)));
    }

    @Test
    void validadeNaoPositivaERecusada() {
        runner.withPropertyValues("agente.validade-codigo=PT0S").run(ctx -> assertThat(ctx).hasFailed());
        runner.withPropertyValues("agente.validade-codigo=-PT1H").run(ctx -> assertThat(ctx).hasFailed());
    }
}
