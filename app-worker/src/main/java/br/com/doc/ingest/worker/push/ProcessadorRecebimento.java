package br.com.doc.ingest.worker.push;

import br.com.doc.ingest.domain.blob.BlobIndisponivelException;
import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import br.com.doc.ingest.domain.push.RejeicaoRecebimento;
import br.com.doc.ingest.domain.push.ResultadosRecebimento;
import br.com.doc.ingest.push.ClassificacaoPush;
import br.com.doc.ingest.push.ClassificadorPush;
import br.com.doc.ingest.push.ConteudoPush;
import br.com.doc.ingest.push.DescompactadorZip;
import br.com.doc.ingest.push.ItemPush;
import br.com.doc.ingest.push.LimitesPush;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Processor da porta push (§6.4, passos 4–5): lê o bruto de um {@code push.recebidos}, abre o ZIP com
 * limites, passa cada XML pelo parser seguro e classifica pela raiz.
 *
 * <p>Qualquer item inseguro, malformado, grande demais ou de raiz desconhecida rejeita o recebimento
 * inteiro (DA-84): grava {@code REJEITADO} com um código de motivo, e o bruto continua no blob para
 * diagnóstico. Se tudo passa, nada é gravado e os itens seguem para a E5-S03 (assinatura, emitente,
 * catálogo). É borda, não core (§9): só fala com portas (DA-32). Reprocessar é seguro: a rejeição é
 * idempotente por recebimento. Blob ausente lança {@link BlobIndisponivelException}, retentável.
 */
public final class ProcessadorRecebimento {

    public static final String TOPICO = "push.recebidos";
    public static final int VERSAO_SCHEMA = 1;

    static final String RAIZ_DESCONHECIDA = "RAIZ_DESCONHECIDA";
    static final String XML_GRANDE = "XML_GRANDE";
    /** O corpo não tem nome no payload (inv. 13: nome de origem não vai ao outbox). */
    static final String NOME_CORPO = "arquivo";

    private final ObjectMapper mapper = new ObjectMapper();
    private final BlobStore blobs;
    private final ResultadosRecebimento resultados;
    private final LimitesPush limites;
    private final DescompactadorZip descompactador;
    private final ClassificadorPush classificador;
    private final Clock clock;

    public ProcessadorRecebimento(BlobStore blobs, ResultadosRecebimento resultados, LimitesPush limites, Clock clock) {
        this.blobs = Objects.requireNonNull(blobs, "blobs");
        this.resultados = Objects.requireNonNull(resultados, "resultados");
        this.limites = Objects.requireNonNull(limites, "limites");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.descompactador = new DescompactadorZip(limites);
        this.classificador = new ClassificadorPush(limites.limiteProfundidade());
    }

    public ResultadoProcessamentoPush processar(MensagemOutbox mensagem) {
        Objects.requireNonNull(mensagem, "mensagem");
        var pendente = decodificar(mensagem);
        byte[] corpo = blobs.ler(pendente.blob()).orElseThrow(() -> new BlobIndisponivelException(pendente.blob()));
        return switch (descompactador.descompactar(NOME_CORPO, corpo)) {
            case ConteudoPush.Rejeitado r -> rejeitar(pendente, r.motivo().name());
            case ConteudoPush.Itens i -> classificar(pendente, i.itens());
        };
    }

    private ResultadoProcessamentoPush classificar(Pendente pendente, List<ItemPush> itens) {
        List<ItemClassificado> classificados = new ArrayList<>(itens.size());
        for (ItemPush item : itens) {
            if (item.bytes().length > limites.maxBytesXml()) {
                return rejeitar(pendente, XML_GRANDE);
            }
            switch (classificador.classificar(item.bytes())) {
                case ClassificacaoPush.Rejeitado r -> {
                    return rejeitar(pendente, r.motivo().name());
                }
                case ClassificacaoPush.Desconhecido d -> {
                    return rejeitar(pendente, RAIZ_DESCONHECIDA);
                }
                case ClassificacaoPush.Classificado c -> classificados.add(new ItemClassificado(item, c.raiz(), c.schema()));
            }
        }
        return new ResultadoProcessamentoPush.Classificado(pendente.tenantId(), pendente.recebimentoId(), classificados);
    }

    private ResultadoProcessamentoPush rejeitar(Pendente pendente, String motivo) {
        resultados.rejeitar(new RejeicaoRecebimento(pendente.tenantId(), pendente.recebimentoId(), motivo, clock.instant()));
        return new ResultadoProcessamentoPush.Rejeitado(motivo);
    }

    private Pendente decodificar(MensagemOutbox m) {
        if (!TOPICO.equals(m.topico()) || m.versaoSchema() != VERSAO_SCHEMA) {
            throw new IllegalArgumentException("mensagem não é " + TOPICO + " v" + VERSAO_SCHEMA);
        }
        try {
            JsonNode n = mapper.readTree(m.payloadJson());
            long id = n.required("recebimento_id").asLong();
            long tenant = n.required("tenant_id").asLong();
            var blob = new BlobRef(n.required("blob_chave").asText(), n.required("sha256").asText());
            if (id <= 0 || tenant <= 0) {
                throw new IllegalArgumentException();
            }
            return new Pendente(tenant, id, blob);
        } catch (Exception e) {
            // sem causa e sem mensagem original: o payload não pode vazar (inv. 13)
            throw new IllegalArgumentException("payload de " + TOPICO + " inválido");
        }
    }

    private record Pendente(long tenantId, long recebimentoId, BlobRef blob) {
    }
}
