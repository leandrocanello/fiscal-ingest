package br.com.doc.ingest.worker.ponta;

import br.com.doc.ingest.domain.coleta.PedidoReivindicacao;
import br.com.doc.ingest.domain.cofre.CofreDeCertificados;
import br.com.doc.ingest.infra.postgres.JdbiEstadoColeta;
import br.com.doc.ingest.infra.postgres.JdbiFilaColeta;
import br.com.doc.ingest.infra.postgres.RelayOutbox;
import br.com.doc.ingest.worker.AplicacaoWorker;
import br.com.doc.ingest.worker.coleta.ColetaAutenticada;
import br.com.doc.ingest.worker.config.PropriedadesWorker;
import br.com.doc.ingest.worker.laco.LacoWorker;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Clock;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static br.com.doc.ingest.worker.ponta.AmbienteCaosWorker.CAMINHO;
import static br.com.doc.ingest.worker.ponta.AmbienteCaosWorker.escalar;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/** Caos (inv. 2): dois workers com ids diferentes no mesmo banco e no mesmo CNPJ; o AN responde devagar. */
@SpringBootTest(classes = AplicacaoWorker.class)
@DisplayName("Caos: dois workers no mesmo CNPJ nunca consultam o AN ao mesmo tempo (E4-S07, inv. 2)")
class DoisWorkersMesmoCnpjTest {

    static final int ATRASO_MS = 800;
    static AmbienteCaosWorker ambiente;

    @DynamicPropertySource
    static void propriedades(DynamicPropertyRegistry r) throws Exception {
        ambiente = AmbienteCaosWorker.subir(r, "worker_caos_dois", "worker-A");
    }

    @AfterAll
    static void parar() {
        if (ambiente != null) {
            ambiente.parar();
        }
    }

    @Autowired LacoWorker lacoA;
    @Autowired ColetaAutenticada coleta;
    @Autowired JdbiFilaColeta fila;
    @Autowired RelayOutbox relay;
    @Autowired PropriedadesWorker propriedades;
    @Autowired CofreDeCertificados cofre;
    @Autowired Jdbi jdbi;
    @Autowired JdbiEstadoColeta estadoColeta;
    @Autowired Clock relogio;

    @Test
    @DisplayName("ciclos paralelos: só um reivindica, o AN vê requisições em série e o ledger não duplica")
    void doisWorkersEmParaleloNaoSobrepoemConsultas() throws Exception {
        ambiente.cadastrarEmpresaComCertificado(cofre, jdbi, estadoColeta, relogio);
        ambiente.stubLoteDeDoisDocumentos(ATRASO_MS);
        LacoWorker lacoB = new LacoWorker(fila, coleta::coletar, relay::publicarPendentes,
                new PedidoReivindicacao("worker-B", propriedades.lease(), propriedades.tamanhoClaim()));

        var largada = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<LacoWorker.ResumoCiclo> a = pool.submit(() -> {
                largada.await();
                return lacoA.ciclo();
            });
            Future<LacoWorker.ResumoCiclo> b = pool.submit(() -> {
                largada.await();
                return lacoB.ciclo();
            });
            largada.countDown();
            var ra = a.get();
            var rb = b.get();

            assertThat(ra.reivindicadas() + rb.reivindicadas()).isEqualTo(1);
            assertThat(ra.falhas() + rb.falhas()).isZero();
        } finally {
            pool.shutdownNow();
        }

        // nunca duas requisições simultâneas: cada uma começa depois de a anterior terminar (atraso fixo)
        List<ServeEvent> eventos = ambiente.an.getAllServeEvents().stream()
                .sorted(java.util.Comparator.comparing(e -> e.getRequest().getLoggedDate())).toList();
        assertThat(eventos).hasSize(2);
        long intervalo = eventos.get(1).getRequest().getLoggedDate().getTime()
                - eventos.get(0).getRequest().getLoggedDate().getTime();
        assertThat(intervalo).isGreaterThanOrEqualTo(ATRASO_MS - 100L);
        ambiente.an.verify(2, postRequestedFor(urlEqualTo(CAMINHO)));

        Jdbi admin = ambiente.admin();
        assertThat(escalar(admin, "select count(*) from ledger_nsu")).isEqualTo(2);
        assertThat(escalar(admin, "select count(distinct nsu) from ledger_nsu")).isEqualTo(2);
        assertThat(escalar(admin, "select coalesce(ult_nsu, 0) from estado_coleta")).isEqualTo(2);
    }
}
