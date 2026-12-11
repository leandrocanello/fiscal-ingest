package br.com.doc.ingest.worker.outbox;

import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import br.com.doc.ingest.domain.outbox.Publicador;
import br.com.doc.ingest.worker.coleta.CodecDocsColetados;
import br.com.doc.ingest.worker.coleta.ConsumidorDocsColetados;
import br.com.doc.ingest.worker.push.ProcessadorRecebimento;

import java.util.Objects;

/**
 * {@link Publicador} único do relay no worker (E4-S07): entrega cada mensagem ao consumidor do seu tópico
 * (§8.2). Tópico desconhecido lança {@link TopicoDesconhecidoException}: a mensagem fica pendente e o relay
 * isola só aquela chave (§6.5), em vez de engolir a mensagem (DA-94). {@code catalogo.mudancas} entra
 * aqui com a E5-S04.
 */
public final class RoteadorOutbox implements Publicador {

    private final Publicador docsColetados;
    private final Publicador pushRecebidos;

    public RoteadorOutbox(Publicador docsColetados, Publicador pushRecebidos) {
        this.docsColetados = Objects.requireNonNull(docsColetados, "docsColetados");
        this.pushRecebidos = Objects.requireNonNull(pushRecebidos, "pushRecebidos");
    }

    /** Composição padrão com os consumidores reais do worker. */
    public static RoteadorOutbox de(ConsumidorDocsColetados consumidor, ProcessadorRecebimento processador) {
        Objects.requireNonNull(processador, "processador");
        return new RoteadorOutbox(consumidor, processador::processar);
    }

    @Override
    public void publicar(MensagemOutbox mensagem) {
        Objects.requireNonNull(mensagem, "mensagem");
        switch (mensagem.topico()) {
            case CodecDocsColetados.TOPICO -> docsColetados.publicar(mensagem);
            case ProcessadorRecebimento.TOPICO -> pushRecebidos.publicar(mensagem);
            default -> throw new TopicoDesconhecidoException(mensagem.topico());
        }
    }
}
