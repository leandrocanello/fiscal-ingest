package br.com.doc.ingest.domain.catalogo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.model.ChaveAcesso;
import java.time.Instant;
import java.util.Arrays;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class ChaveSaidaSemXmlTest {

    private static final String VALOR = "35261011111111000191550010000001231000001230";
    private static final ChaveAcesso CHAVE = new ChaveAcesso(VALOR);
    private static final Instant DESDE = Instant.parse("2026-11-02T12:00:00Z");

    private static ChaveSaidaSemXml item(long id, int serie, long numero, String modelo) {
        return new ChaveSaidaSemXml(id, CHAVE, serie, numero, modelo, SituacaoDocumento.SO_CHAVE, DESDE, false);
    }

    @Test
    void validaCampos() {
        ChaveSaidaSemXml ok = item(7L, 1, 123L, "55");
        assertThat(ok.serie()).isEqualTo(CHAVE.serie());
        assertThat(ok.numero()).isEqualTo(CHAVE.numero());

        assertThatThrownBy(() -> item(0L, 1, 123L, "55")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ChaveSaidaSemXml(7L, null, 1, 123L, "55", SituacaoDocumento.SO_CHAVE, DESDE, false))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ChaveSaidaSemXml(7L, CHAVE, 1, 123L, "55", null, DESDE, false))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ChaveSaidaSemXml(7L, CHAVE, 1, 123L, "55", SituacaoDocumento.SO_CHAVE, null, false))
                .isInstanceOf(NullPointerException.class);
        // série, número e modelo precisam bater com a chave (são derivados dela, DA-103)
        assertThatThrownBy(() -> item(7L, 2, 123L, "55")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> item(7L, 1, 124L, "55")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> item(7L, 1, 123L, "65")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void daChaveDerivaSerieNumeroEModelo() {
        ChaveSaidaSemXml derivado = ChaveSaidaSemXml.daChave(7L, CHAVE, SituacaoDocumento.CANCELADA, DESDE, true);
        assertThat(derivado).isEqualTo(new ChaveSaidaSemXml(
                7L, CHAVE, 1, 123L, "55", SituacaoDocumento.CANCELADA, DESDE, true));
    }

    @Test
    void naoTemBytesNemBlobRefNemDestinatario() {
        assertThat(Arrays.stream(ChaveSaidaSemXml.class.getRecordComponents()))
                .allSatisfy(c -> {
                    assertThat(c.getType()).isNotEqualTo(byte[].class).isNotEqualTo(BlobRef.class);
                    assertThat(c.getName().toLowerCase(Locale.ROOT)).doesNotContain("destinat");
                });
    }

    @Test
    void toStringNaoExpoeAChave() {
        assertThat(item(7L, 1, 123L, "55").toString()).doesNotContain(VALOR);
    }
}
