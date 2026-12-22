package br.com.doc.ingest.adapter.nfse.doc;

import br.com.doc.ingest.domain.model.Nsu;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.Size;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

/** Propriedades do {@link ArquivoXmlDecoder} (ADR-026). */
class ArquivoXmlDecoderPropriedadesTest {

    private final ArquivoXmlDecoder decoder = new ArquivoXmlDecoder();

    @Property
    void idaEVoltaPreservaBytes(@ForAll @Size(min = 1, max = 4096) byte[] bytes) throws IOException {
        assertThat(decoder.decodificar(new Nsu(1), ArquivoXmlDecoderTest.gzipBase64(bytes))).isEqualTo(bytes);
    }

    @Property
    void nuncaLancaOutraExcecao(@ForAll("conteudos") String conteudo) {
        try {
            decoder.decodificar(new Nsu(1), conteudo);
        } catch (ArquivoXmlInvalidoException esperada) {
            // único tipo de falha permitido
        }
    }

    @Provide
    Arbitrary<String> conteudos() {
        return Arbitraries.oneOf(
                Arbitraries.strings().ofMaxLength(200),
                Arbitraries.strings().withCharRange('A', 'Z').withChars('+', '/', '=', '\n').ofMaxLength(200),
                Arbitraries.just(null));
    }
}
