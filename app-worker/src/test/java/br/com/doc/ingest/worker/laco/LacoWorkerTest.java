package br.com.doc.ingest.worker.laco;

import br.com.doc.ingest.domain.adapter.Cursor;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.coleta.ColetaReivindicada;
import br.com.doc.ingest.domain.coleta.FilaColeta;
import br.com.doc.ingest.domain.coleta.PedidoReivindicacao;
import br.com.doc.ingest.domain.coleta.PosicaoColeta;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.model.Nsu;
import br.com.doc.ingest.worker.coleta.ResultadoColeta;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Passo 6 da E4-S07: um ciclo = claim → coleta de cada item → relay da outbox; falhas isoladas. */
class LacoWorkerTest {

    private static final Instant AGORA = Instant.parse("2026-12-01T12:00:00Z");
    private static final PedidoReivindicacao PEDIDO =
            new PedidoReivindicacao("worker-1", Duration.ofMinutes(5), 3);

    private final FilaFalsa fila = new FilaFalsa();
    private final List<String> ordem = new ArrayList<>();

    private static ColetaReivindicada item(String cnpj) {
        ChaveColeta chave = new ChaveColeta(new FonteId("nfe-nacional"), new Cnpj(cnpj), Ambiente.HOMOLOGACAO);
        return new ColetaReivindicada(new PosicaoColeta(chave, Cursor.inicial(), new Nsu(0), 0),
                "worker-1", AGORA.plusSeconds(300));
    }

    private static String cnpj(ColetaReivindicada r) {
        return r.posicao().chave().cnpj().valor();
    }

    @Test
    void reivindicaComOPedidoConfiguradoColetaCadaItemEDepoisPublicaAOutbox() {
        fila.devolver = List.of(item("11222333000181"), item("11444777000161"));
        LacoWorker laco = new LacoWorker(fila,
                r -> { ordem.add("coleta " + cnpj(r)); return new ResultadoColeta.SemAdapter(); },
                () -> { ordem.add("relay"); return 4; },
                PEDIDO);

        LacoWorker.ResumoCiclo resumo = laco.ciclo();

        assertThat(fila.pedidos).containsExactly(PEDIDO);
        assertThat(ordem).containsExactly("coleta 11222333000181", "coleta 11444777000161", "relay");
        assertThat(resumo).isEqualTo(new LacoWorker.ResumoCiclo(2, 0, 4));
    }

    @Test
    void excecaoNumaColetaNaoImpedeAsDemaisNemORelay() {
        fila.devolver = List.of(item("11222333000181"), item("11444777000161"));
        LacoWorker laco = new LacoWorker(fila,
                r -> {
                    ordem.add("coleta " + cnpj(r));
                    if (cnpj(r).equals("11222333000181")) {
                        throw new IllegalStateException("falha de teste");
                    }
                    return new ResultadoColeta.SemAdapter();
                },
                () -> { ordem.add("relay"); return 0; },
                PEDIDO);

        LacoWorker.ResumoCiclo resumo = laco.ciclo();

        assertThat(ordem).containsExactly("coleta 11222333000181", "coleta 11444777000161", "relay");
        assertThat(resumo).isEqualTo(new LacoWorker.ResumoCiclo(2, 1, 0));
    }

    @Test
    void cadaColetaRodaComFonteAmbienteECnpjMascaradoNoMdcQueELimpoDepois() {
        fila.devolver = List.of(item("11222333000181"), item("11444777000161"));
        List<java.util.Map<String, String>> vistos = new ArrayList<>();
        LacoWorker laco = new LacoWorker(fila,
                r -> {
                    vistos.add(org.slf4j.MDC.getCopyOfContextMap());
                    if (cnpj(r).equals("11222333000181")) {
                        throw new IllegalStateException("falha de teste");
                    }
                    return new ResultadoColeta.SemAdapter();
                },
                () -> { vistos.add(org.slf4j.MDC.getCopyOfContextMap()); return 0; },
                PEDIDO);

        laco.ciclo();

        assertThat(vistos).hasSize(3);
        assertThat(vistos.get(0)).containsEntry("fonte", "nfe-nacional").containsEntry("ambiente", "HOMOLOGACAO")
                .containsEntry("cnpj", "***0181");
        assertThat(vistos.get(1)).containsEntry("cnpj", "***0161");
        assertThat(vistos.get(2) == null ? java.util.Map.<String, String>of() : vistos.get(2))
                .doesNotContainKeys("fonte", "ambiente", "cnpj");
        assertThat(org.slf4j.MDC.getCopyOfContextMap()).isNullOrEmpty();
    }

    @Test
    void excecaoDoRelayNaoDerrubaOLaco() {
        fila.devolver = List.of(item("11222333000181"));
        LacoWorker laco = new LacoWorker(fila,
                r -> new ResultadoColeta.SemAdapter(),
                () -> { throw new IllegalStateException("postgres fora"); },
                PEDIDO);

        LacoWorker.ResumoCiclo primeiro = laco.ciclo();
        LacoWorker.ResumoCiclo segundo = laco.ciclo();

        assertThat(primeiro).isEqualTo(new LacoWorker.ResumoCiclo(1, 0, 0));
        assertThat(segundo).isEqualTo(new LacoWorker.ResumoCiclo(1, 0, 0));
        assertThat(fila.pedidos).hasSize(2);
    }

    @Test
    void excecaoNoClaimNaoDerrubaOLacoERelayAindaRoda() {
        fila.falhar = true;
        LacoWorker laco = new LacoWorker(fila,
                r -> { ordem.add("coleta"); return new ResultadoColeta.SemAdapter(); },
                () -> { ordem.add("relay"); return 1; },
                PEDIDO);

        LacoWorker.ResumoCiclo resumo = laco.ciclo();

        assertThat(ordem).containsExactly("relay");
        assertThat(resumo).isEqualTo(new LacoWorker.ResumoCiclo(0, 0, 1));
    }

    @Test
    void semNadaParaColetarAindaPublicaAOutbox() {
        LacoWorker laco = new LacoWorker(fila,
                r -> { ordem.add("coleta"); return new ResultadoColeta.SemAdapter(); },
                () -> { ordem.add("relay"); return 2; },
                PEDIDO);

        assertThat(laco.ciclo()).isEqualTo(new LacoWorker.ResumoCiclo(0, 0, 2));
        assertThat(ordem).containsExactly("relay");
    }

    private static final class FilaFalsa implements FilaColeta {
        List<ColetaReivindicada> devolver = List.of();
        boolean falhar;
        final List<PedidoReivindicacao> pedidos = new ArrayList<>();

        @Override
        public List<ColetaReivindicada> reivindicar(PedidoReivindicacao pedido) {
            pedidos.add(pedido);
            if (falhar) {
                throw new IllegalStateException("banco fora");
            }
            return devolver;
        }

        @Override
        public boolean renovar(ChaveColeta chave, String dono, Duration lease) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean liberar(ChaveColeta chave, String dono, Instant proximoDue) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void registrarBloqueio(ChaveColeta chave, Instant bloqueadoAte) {
            throw new UnsupportedOperationException();
        }
    }
}
