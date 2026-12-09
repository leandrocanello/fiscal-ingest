package br.com.doc.ingest.worker.coleta;

import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.ledger.StatusNsu;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.Documento;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.model.Nsu;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CodecDocsColetadosTest {

    private static final String SHA = "a".repeat(64);
    private static final Cnpj CNPJ = new Cnpj("11222333000181");
    private static final ChaveColeta CHAVE =
            new ChaveColeta(new FonteId("fake"), CNPJ, Ambiente.HOMOLOGACAO);
    private static final Instant QUANDO = Instant.parse("2026-11-01T10:15:30.123Z");

    private final CodecDocsColetados codec = new CodecDocsColetados();

    private static Documento documento(Optional<BlobRef> blob) {
        return new Documento(UUID.randomUUID(), CHAVE.fonte(), CNPJ, "55", new Nsu(42), QUANDO,
                "COMPLETO", "procNFe_v4.00", StatusNsu.BAIXADO, Optional.empty(), blob);
    }

    private static Documento documento() {
        return documento(Optional.of(new BlobRef("raw/pull/fake/x.envelope.xml", SHA)));
    }

    @Test
    void idaEVoltaPreservaTudo() {
        DocColetado d = codec.decodificar(codec.codificar(CHAVE, documento()));

        assertThat(d.fonte()).isEqualTo(new FonteId("fake"));
        assertThat(d.cnpjConsultado()).isEqualTo(CNPJ);
        assertThat(d.ambiente()).isEqualTo(Ambiente.HOMOLOGACAO);
        assertThat(d.nsu()).isEqualTo(new Nsu(42));
        assertThat(d.blob()).isEqualTo(new BlobRef("raw/pull/fake/x.envelope.xml", SHA));
        assertThat(d.schema()).isEqualTo("procNFe_v4.00");
        assertThat(d.recebidoEm()).isEqualTo(QUANDO);
    }

    @Test
    void mensagemTemTopicoChaveEIdempotenciaDeterministicos() {
        MensagemOutbox m = codec.codificar(CHAVE, documento());

        assertThat(m.topico()).isEqualTo("docs.coletados");
        assertThat(m.chave()).isEqualTo(CNPJ.valor());
        assertThat(m.versaoSchema()).isEqualTo(1);
        assertThat(m.chaveIdempotencia())
                .isEqualTo("docs.coletados:fake:HOMOLOGACAO:" + CNPJ.valor() + ":42");
    }

    @Test
    void leDepoisDeNormalizacaoJsonb() {
        MensagemOutbox m = codec.codificar(CHAVE, documento());
        String reordenado = """
                { "schema" : "procNFe_v4.00", "recebidoEm":"2026-11-01T10:15:30.123Z",
                  "nsu":42, "ambiente":"HOMOLOGACAO", "sha256":"%s",
                  "blobChave":"raw/pull/fake/x.envelope.xml", "cnpjConsultado":"%s", "fonte":"fake" }
                """.formatted(SHA, CNPJ.valor());
        MensagemOutbox normalizada = new MensagemOutbox(m.topico(), m.chave(), m.versaoSchema(),
                m.chaveIdempotencia(), reordenado);

        assertThat(codec.decodificar(normalizada)).isEqualTo(codec.decodificar(m));
    }

    @Test
    void versaoDesconhecidaEhRecusada() {
        MensagemOutbox m = codec.codificar(CHAVE, documento());
        MensagemOutbox futura = new MensagemOutbox(m.topico(), m.chave(), 2,
                m.chaveIdempotencia(), m.payloadJson());

        assertThatThrownBy(() -> codec.decodificar(futura))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("versão");
    }

    @Test
    void payloadNaoTemXml() {
        String json = codec.codificar(CHAVE, documento()).payloadJson();

        assertThat(json).doesNotContain("<").doesNotContain("&lt;");
    }

    @Test
    void documentoSemBlobNaoSeCodifica() {
        assertThatThrownBy(() -> codec.codificar(CHAVE, documento(Optional.empty())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void payloadInvalidoNaoEcoaConteudo() {
        MensagemOutbox m = codec.codificar(CHAVE, documento());
        MensagemOutbox ruim = new MensagemOutbox(m.topico(), m.chave(), 1, m.chaveIdempotencia(),
                "{\"segredo\":\"SENHA-XYZ\", quebrado");

        assertThatThrownBy(() -> codec.decodificar(ruim))
                .isInstanceOf(IllegalArgumentException.class)
                .satisfies(e -> {
                    assertThat(e.getMessage()).doesNotContain("SENHA-XYZ");
                    assertThat(e.getCause()).isNull();
                });
    }
}
