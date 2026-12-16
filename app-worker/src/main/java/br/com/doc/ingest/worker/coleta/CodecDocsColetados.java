package br.com.doc.ingest.worker.coleta;

import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.Documento;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.model.Nsu;
import br.com.doc.ingest.domain.outbox.CodificadorColetado;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Instant;

/**
 * Converte o documento coletado na mensagem {@code docs.coletados} (§8.2) e de volta.
 * Payload = metadado + chave/sha256 do blob; nunca o XML (inv. 3). Erros de leitura não ecoam o
 * payload (inv. 13).
 */
public final class CodecDocsColetados implements CodificadorColetado {

    public static final String TOPICO = "docs.coletados";
    public static final int VERSAO_SCHEMA = 1;

    private final ObjectMapper mapper = new ObjectMapper();

    @Override
    public MensagemOutbox codificar(ChaveColeta chave, Documento doc) {
        BlobRef blob = doc.blobRef().orElseThrow(
                () -> new IllegalArgumentException("documento sem blob não vira mensagem (inv. 5)"));
        ObjectNode n = mapper.createObjectNode();
        n.put("fonte", chave.fonte().id());
        n.put("cnpjConsultado", chave.cnpj().valor());
        n.put("ambiente", chave.ambiente().name());
        n.put("nsu", doc.nsu().valor());
        n.put("blobChave", blob.chave());
        n.put("sha256", blob.sha256());
        n.put("schema", doc.schema());
        n.put("recebidoEm", doc.recebidoEm().toString());
        String idem = TOPICO + ":" + chave.fonte().id() + ":" + chave.ambiente().name()
                + ":" + chave.cnpj().valor() + ":" + doc.nsu().valor();
        return new MensagemOutbox(TOPICO, chave.cnpj().valor(), VERSAO_SCHEMA, idem, n.toString());
    }

    public DocColetado decodificar(MensagemOutbox m) {
        if (m.versaoSchema() != VERSAO_SCHEMA) {
            throw new IllegalArgumentException("versão de schema não suportada: " + m.versaoSchema());
        }
        try {
            JsonNode n = mapper.readTree(m.payloadJson());
            return new DocColetado(
                    new FonteId(texto(n, "fonte")),
                    new Cnpj(texto(n, "cnpjConsultado")),
                    Ambiente.valueOf(texto(n, "ambiente")),
                    new Nsu(n.required("nsu").asLong()),
                    new BlobRef(texto(n, "blobChave"), texto(n, "sha256")),
                    texto(n, "schema"),
                    Instant.parse(texto(n, "recebidoEm")));
        } catch (JsonProcessingException | RuntimeException e) {
            // sem causa e sem mensagem original: o payload não pode vazar (inv. 13)
            throw new IllegalArgumentException("payload de " + TOPICO + " inválido");
        }
    }

    private static String texto(JsonNode n, String campo) {
        return n.required(campo).asText();
    }
}
