package br.com.doc.ingest.worker.outbox;

import br.com.doc.ingest.domain.feed.MudancaCatalogo;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import br.com.doc.ingest.domain.outbox.Publicador;
import br.com.doc.ingest.worker.coleta.CodecDocsColetados;
import br.com.doc.ingest.worker.coleta.ConsumidorDocsColetados;
import br.com.doc.ingest.worker.push.ProcessadorRecebimento;

import java.util.Objects;

/**
 * {@link Publicador} único do relay no worker (E4-S07): entrega cada mensagem ao consumidor do seu tópico
 * (§8.2). Tópico desconhecido lança {@link TopicoDesconhecidoException}: a mensagem fica pendente e o relay
 * isola só aquela chave (§6.5), em vez de engolir a mensagem (DA-94). {@code catalogo.mudancas} vai ao
 * sequenciador do feed (E5-S04, §11.3).
 */
public final class RoteadorOutbox implements Publicador {

    private final Publicador docsColetados;
    private final Publicador pushRecebidos;
    private final Publicador mudancasCatalogo;

    public RoteadorOutbox(Publicador docsColetados, Publicador pushRecebidos, Publicador mudancasCatalogo) {
        this.docsColetados = Objects.requireNonNull(docsColetados, "docsColetados");
        this.pushRecebidos = Objects.requireNonNull(pushRecebidos, "pushRecebidos");
        this.mudancasCatalogo = Objects.requireNonNull(mudancasCatalogo, "mudancasCatalogo");
    }

    /** Composição padrão com os consumidores reais do worker. */
    public static RoteadorOutbox de(ConsumidorDocsColetados consumidor, ProcessadorRecebimento processador,
                                    Publicador sequenciadorFeed) {
        Objects.requireNonNull(processador, "processador");
        return new RoteadorOutbox(consumidor, processador::processar, sequenciadorFeed);
    }

    @Override
    public void publicar(MensagemOutbox mensagem) {
        Objects.requireNonNull(mensagem, "mensagem");
        switch (mensagem.topico()) {
            case CodecDocsColetados.TOPICO -> docsColetados.publicar(mensagem);
            case ProcessadorRecebimento.TOPICO -> pushRecebidos.publicar(mensagem);
            case MudancaCatalogo.TOPICO -> mudancasCatalogo.publicar(mensagem);
            default -> throw new TopicoDesconhecidoException(mensagem.topico());
        }
    }
}
