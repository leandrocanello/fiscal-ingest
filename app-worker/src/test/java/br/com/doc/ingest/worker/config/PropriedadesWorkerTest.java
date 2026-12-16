package br.com.doc.ingest.worker.config;

import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.worker.coleta.PoliticaColeta;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Configuração do worker (E4-S07, ADR-027): URLs do AN só por configuração (inv. 14, DA-7) e padrões
 * para o laço de coleta. Sem banco: só o binding.
 */
class PropriedadesWorkerTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({PropriedadesWorker.class, PropriedadesNfe.class})
    static class SoPropriedades {
    }

    private final ApplicationContextRunner contexto = new ApplicationContextRunner()
            .withUserConfiguration(SoPropriedades.class);

    @Test
    void urlsDeDistribuicaoPorAmbienteViramUri() {
        contexto.withPropertyValues(
                        "fiscal.nfe.ambientes.homologacao.ligado=true",
                        "fiscal.nfe.ambientes.homologacao.distribuicao-url=https://localhost:8443/hom",
                        "fiscal.nfe.ambientes.producao.ligado=true",
                        "fiscal.nfe.ambientes.producao.distribuicao-url=https://localhost:8443/prod")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    PropriedadesNfe nfe = ctx.getBean(PropriedadesNfe.class);
                    assertThat(nfe.distribuicaoUrl(Ambiente.HOMOLOGACAO))
                            .contains(URI.create("https://localhost:8443/hom"));
                    assertThat(nfe.distribuicaoUrl(Ambiente.PRODUCAO))
                            .contains(URI.create("https://localhost:8443/prod"));
                    assertThat(nfe.ambientesLigados())
                            .containsExactlyInAnyOrder(Ambiente.HOMOLOGACAO, Ambiente.PRODUCAO);
                });
    }

    @Test
    void ambienteDesligadoNaoTemUrlNemAdapter() {
        contexto.withPropertyValues(
                        "fiscal.nfe.ambientes.homologacao.ligado=true",
                        "fiscal.nfe.ambientes.homologacao.distribuicao-url=https://localhost:8443/hom")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    PropriedadesNfe nfe = ctx.getBean(PropriedadesNfe.class);
                    assertThat(nfe.distribuicaoUrl(Ambiente.PRODUCAO)).isEmpty();
                    assertThat(nfe.ambientesLigados()).containsExactly(Ambiente.HOMOLOGACAO);
                });
    }

    @Test
    void urlVaziaVindaDoAmbienteContaComoAusente() {
        contexto.withPropertyValues(
                        "fiscal.nfe.ambientes.producao.ligado=false",
                        "fiscal.nfe.ambientes.producao.distribuicao-url=")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx.getBean(PropriedadesNfe.class).ambientesLigados()).isEmpty();
                });
    }

    @Test
    void ambienteLigadoSemUrlImpedeASubidaComMensagemClara() {
        contexto.withPropertyValues("fiscal.nfe.ambientes.producao.ligado=true")
                .run(ctx -> {
                    assertThat(ctx).hasFailed();
                    assertThat(ctx.getStartupFailure())
                            .rootCause()
                            .hasMessageContaining("fiscal.nfe.ambientes.producao.distribuicao-url")
                            .hasMessageContaining("FISCAL_NFE_PRODUCAO_DISTRIBUICAO_URL");
                });
    }

    @Test
    void urlRelativaImpedeASubida() {
        contexto.withPropertyValues(
                        "fiscal.nfe.ambientes.homologacao.ligado=true",
                        "fiscal.nfe.ambientes.homologacao.distribuicao-url=/sem/host")
                .run(ctx -> {
                    assertThat(ctx).hasFailed();
                    assertThat(ctx.getStartupFailure()).rootCause()
                            .hasMessageContaining("fiscal.nfe.ambientes.homologacao.distribuicao-url");
                });
    }

    @Test
    void workerTemPadroesSensatos() {
        contexto.run(ctx -> {
            assertThat(ctx).hasNotFailed();
            PropriedadesWorker w = ctx.getBean(PropriedadesWorker.class);
            assertThat(w.id()).isNotBlank();
            assertThat(w.lease()).isPositive();
            assertThat(w.tamanhoClaim()).isPositive();
            assertThat(w.fixedDelay()).isPositive();
            PoliticaColeta p = w.politicaColeta();
            assertThat(p.lease()).isEqualTo(w.lease());
            assertThat(p.janelaVazio()).isEqualTo(Duration.ofHours(1));
            assertThat(p.maxPaginas()).isPositive();
            assertThat(ctx.getBean(PropriedadesNfe.class).ambientesLigados()).isEmpty();
        });
    }

    @Test
    void workerAceitaSobrescrita() {
        contexto.withPropertyValues(
                        "fiscal.worker.id=worker-a",
                        "fiscal.worker.lease=2m",
                        "fiscal.worker.tamanho-claim=7",
                        "fiscal.worker.fixed-delay=15s",
                        "fiscal.worker.coleta.pausa-padrao=10m",
                        "fiscal.worker.coleta.janela-vazio=65m",
                        "fiscal.worker.coleta.max-paginas=3",
                        "fiscal.worker.coleta.pausa-falha=1m")
                .run(ctx -> {
                    PropriedadesWorker w = ctx.getBean(PropriedadesWorker.class);
                    assertThat(w.id()).isEqualTo("worker-a");
                    assertThat(w.tamanhoClaim()).isEqualTo(7);
                    assertThat(w.fixedDelay()).isEqualTo(Duration.ofSeconds(15));
                    assertThat(w.politicaColeta()).isEqualTo(new PoliticaColeta(Duration.ofMinutes(10),
                            Duration.ofMinutes(65), Duration.ofMinutes(2), 3, Duration.ofMinutes(1)));
                });
    }

    @Test
    void tamanhoDoClaimInvalidoImpedeASubida() {
        contexto.withPropertyValues("fiscal.worker.tamanho-claim=0")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void applicationYmlNaoTrazUrlDoAnSoVariaveisDeAmbiente() throws IOException {
        String yml = Files.readString(Path.of("src/main/resources/application.yml"));
        assertThat(yml).doesNotContain("http://", "https://", "fazenda.gov.br", ".asmx", "?wsdl");
        assertThat(yml).contains(
                "${FISCAL_NFE_HOMOLOGACAO_DISTRIBUICAO_URL",
                "${FISCAL_NFE_PRODUCAO_DISTRIBUICAO_URL");
    }
}
