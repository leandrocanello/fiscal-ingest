package br.com.doc.ingest.worker.config;

import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.coleta.ColetaReivindicada;
import br.com.doc.ingest.domain.coleta.FilaColeta;
import br.com.doc.ingest.domain.coleta.PedidoReivindicacao;
import br.com.doc.ingest.worker.coleta.ResultadoColeta;
import br.com.doc.ingest.worker.laco.LacoWorker;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Passo 6 da E4-S07: o agendamento é um bean fino sobre o {@link LacoWorker}, desligável por propriedade. */
class AgendamentoWorkerTest {

    @Configuration(proxyBeanMethods = false)
    static class ComLaco {
        @Bean
        LacoWorker lacoWorker() {
            return new LacoWorker(new FilaVazia(), r -> new ResultadoColeta.SemAdapter(), () -> 0,
                    new PedidoReivindicacao("w", Duration.ofMinutes(1), 1));
        }
    }

    private final ApplicationContextRunner contexto = new ApplicationContextRunner()
            .withUserConfiguration(ComLaco.class, AgendamentoConfig.class)
            .withPropertyValues("fiscal.worker.fixed-delay=30s");

    @Test
    void ligadoPorPadrao() {
        contexto.run(ctx -> assertThat(ctx).hasSingleBean(AgendamentoWorker.class));
    }

    @Test
    void desligavelPorPropriedade() {
        contexto.withPropertyValues("fiscal.worker.agendamento.ligado=false")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx).doesNotHaveBean(AgendamentoWorker.class);
                });
    }

    @Test
    void tickUsaOFixedDelayConfiguradoEDelegaAoCiclo() throws Exception {
        Scheduled s = AgendamentoWorker.class.getMethod("tick").getAnnotation(Scheduled.class);
        assertThat(s.fixedDelayString()).isEqualTo("${fiscal.worker.fixed-delay}");

        contexto.run(ctx -> ctx.getBean(AgendamentoWorker.class).tick());
    }

    static final java.util.concurrent.atomic.AtomicInteger RELAYS = new java.util.concurrent.atomic.AtomicInteger();

    @Configuration(proxyBeanMethods = false)
    @org.springframework.scheduling.annotation.EnableScheduling
    static class ComAgendador {
        @Bean
        LacoWorker lacoWorker() {
            return new LacoWorker(new FilaVazia(), r -> new ResultadoColeta.SemAdapter(),
                    RELAYS::incrementAndGet, new PedidoReivindicacao("w", Duration.ofMinutes(1), 1));
        }
    }

    @Test
    void comAgendadorLigadoOCicloRodaSozinhoNoFormatoSimplesDeDuracao() {
        new ApplicationContextRunner()
                .withUserConfiguration(ComAgendador.class, AgendamentoConfig.class)
                .withPropertyValues("fiscal.worker.fixed-delay=10ms")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    long limite = System.nanoTime() + Duration.ofSeconds(5).toNanos();
                    while (RELAYS.get() < 2 && System.nanoTime() < limite) {
                        Thread.onSpinWait();
                    }
                    assertThat(RELAYS.get()).isGreaterThanOrEqualTo(2);
                });
    }

    private static final class FilaVazia implements FilaColeta {
        @Override
        public List<ColetaReivindicada> reivindicar(PedidoReivindicacao pedido) {
            return List.of();
        }

        @Override
        public boolean renovar(ChaveColeta chave, String dono, Duration lease) {
            return false;
        }

        @Override
        public boolean liberar(ChaveColeta chave, String dono, Instant proximoDue) {
            return false;
        }

        @Override
        public void registrarBloqueio(ChaveColeta chave, Instant bloqueadoAte) {
        }
    }
}
