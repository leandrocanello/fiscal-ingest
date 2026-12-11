package br.com.doc.ingest.worker.laco;

import br.com.doc.ingest.domain.coleta.ColetaReivindicada;
import br.com.doc.ingest.domain.coleta.FilaColeta;
import br.com.doc.ingest.domain.coleta.PedidoReivindicacao;
import br.com.doc.ingest.worker.coleta.ResultadoColeta;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Objects;

/**
 * Um ciclo do worker (§6.3): reivindica estados vencidos, coleta cada um e, no fim, publica a outbox.
 * Falha numa coleta não impede as demais, e falha do claim ou do relay não derruba o laço: tudo é logado
 * só com o tipo da exceção (sem mensagem, que pode trazer dado do banco ou da fonte; inv. 13). Uma coleta
 * que falhou fica com o lease até ele vencer. Sem Spring: o agendamento é um bean fino em {@code worker.config}.
 */
public final class LacoWorker {

    private static final Logger LOG = LoggerFactory.getLogger(LacoWorker.class);

    /** Coleta de um item reivindicado (na composição, {@code ColetaAutenticada::coletar}). */
    @FunctionalInterface
    public interface Coleta {
        ResultadoColeta coletar(ColetaReivindicada reivindicada);
    }

    /** Publicação das mensagens pendentes da outbox (na composição, {@code RelayOutbox::publicarPendentes}). */
    @FunctionalInterface
    public interface Relay {
        int publicarPendentes();
    }

    /** O que um ciclo fez: itens reivindicados, coletas que lançaram exceção e mensagens publicadas. */
    public record ResumoCiclo(int reivindicadas, int falhas, int publicadas) {
    }

    private final FilaColeta fila;
    private final Coleta coleta;
    private final Relay relay;
    private final PedidoReivindicacao pedido;

    public LacoWorker(FilaColeta fila, Coleta coleta, Relay relay, PedidoReivindicacao pedido) {
        this.fila = Objects.requireNonNull(fila, "fila");
        this.coleta = Objects.requireNonNull(coleta, "coleta");
        this.relay = Objects.requireNonNull(relay, "relay");
        this.pedido = Objects.requireNonNull(pedido, "pedido");
    }

    public ResumoCiclo ciclo() {
        List<ColetaReivindicada> itens = reivindicar();
        int falhas = 0;
        for (ColetaReivindicada item : itens) {
            try {
                ResultadoColeta r = coleta.coletar(item);
                LOG.debug("coleta concluída: fonte={} ambiente={} resultado={}",
                        item.posicao().chave().fonte().id(), item.posicao().chave().ambiente(),
                        r.getClass().getSimpleName());
            } catch (RuntimeException e) {
                falhas++;
                LOG.error("coleta falhou: fonte={} ambiente={} erro={}",
                        item.posicao().chave().fonte().id(), item.posicao().chave().ambiente(),
                        e.getClass().getName());
            }
        }
        return new ResumoCiclo(itens.size(), falhas, publicar());
    }

    private List<ColetaReivindicada> reivindicar() {
        try {
            return fila.reivindicar(pedido);
        } catch (RuntimeException e) {
            LOG.error("claim falhou: erro={}", e.getClass().getName());
            return List.of();
        }
    }

    private int publicar() {
        try {
            return relay.publicarPendentes();
        } catch (RuntimeException e) {
            LOG.error("relay da outbox falhou: erro={}", e.getClass().getName());
            return 0;
        }
    }
}
