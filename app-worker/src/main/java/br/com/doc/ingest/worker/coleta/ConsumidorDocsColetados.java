package br.com.doc.ingest.worker.coleta;

import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.ledger.LocalizadorLedger;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import br.com.doc.ingest.domain.outbox.Publicador;
import br.com.doc.ingest.worker.processador.ItemColetado;
import br.com.doc.ingest.worker.processador.ProcessadorColetado;

import java.util.Objects;

/**
 * Consumidor do tópico {@code docs.coletados} (§8.2): decodifica a mensagem, resolve a linha do ledger e
 * chama o processor. Plugado como {@link Publicador} do relay do outbox.
 *
 * <p>Lançar deixa a mensagem pendente (o relay tenta de novo), o que serve para falhas retentáveis: ledger
 * ainda ausente, blob indisponível, falha de catálogo. Resultados sem tenant, schema desconhecido ou
 * conteúdo inválido <b>não</b> lançam: lançar travaria a chave do CNPJ no relay para sempre; o bruto
 * continua guardado para reprocesso. Mensagens de erro nunca ecoam o payload (inv. 13).
 */
public final class ConsumidorDocsColetados implements Publicador {

    private final CodecDocsColetados codec;
    private final LocalizadorLedger localizador;
    private final ProcessadorColetado processador;

    public ConsumidorDocsColetados(
            CodecDocsColetados codec, LocalizadorLedger localizador, ProcessadorColetado processador) {
        this.codec = Objects.requireNonNull(codec, "codec");
        this.localizador = Objects.requireNonNull(localizador, "localizador");
        this.processador = Objects.requireNonNull(processador, "processador");
    }

    @Override
    public void publicar(MensagemOutbox mensagem) {
        if (!CodecDocsColetados.TOPICO.equals(mensagem.topico())) {
            return;
        }
        DocColetado doc = codec.decodificar(mensagem);
        long ledgerId = localizador.idDoNsu(new ChaveColeta(doc.fonte(), doc.cnpjConsultado(), doc.ambiente()), doc.nsu())
                .orElseThrow(() -> new IllegalStateException("NSU ainda sem linha no ledger; tentar de novo"));
        processador.processar(new ItemColetado(doc.fonte(), doc.cnpjConsultado(), doc.ambiente(), doc.nsu(),
                ledgerId, doc.blob(), doc.schema(), doc.recebidoEm()));
    }
}
