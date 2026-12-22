package br.com.doc.ingest.adapter.nfse.mapping;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.doc.ingest.adapter.nfse.json.LeitorRespostaAdn;
import br.com.doc.ingest.adapter.nfse.json.LeitorRespostaAdn.Valida;
import br.com.doc.ingest.domain.adapter.Desfecho;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.From;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.NotEmpty;
import net.jqwik.api.constraints.Size;

/** DA-125 + inv. 13: erros nunca dão Ok e o motivo nunca traz a Descricao do servidor. */
class TradutorRespostaAdnPropriedadesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private final TradutorRespostaAdn tradutor = new TradutorRespostaAdn();
    private final LeitorRespostaAdn leitor = new LeitorRespostaAdn();

    @Provide
    Arbitrary<String> codigos() {
        return Arbitraries.oneOf(
                Arbitraries.of("E2210", "E2211", "E2212", "E2213", "E2214", "E2220", "E2230", "E2240",
                        "E2241", "E2243", "E2244", "E2245", "E2246", "E2247", "E999"),
                Arbitraries.strings().ofMinLength(1).ofMaxLength(12).filter(s -> !s.isBlank()));
    }

    @Property
    void nenhumConjuntoNaoVazioDeErrosDaOk(
            @ForAll @NotEmpty @Size(max = 6) List<@From("codigos") String> erros,
            @ForAll @IntRange(min = 200, max = 499) int status) {
        Desfecho d = tradutor.deLeitura(status, new Valida(List.of(), erros));
        assertThat(d).isNotInstanceOf(Desfecho.Ok.class).isNotInstanceOf(Desfecho.LimiteAtingido.class);
    }

    @Property
    void motivoNuncaContemADescricao(
            @ForAll @NotEmpty @Size(max = 4) List<@From("codigos") String> erros,
            @ForAll("descricoes") String descricao) throws Exception {
        ObjectNode raiz = JSON.createObjectNode();
        ArrayNode lista = raiz.putArray("Erros");
        erros.forEach(c -> lista.addObject().put("Codigo", c).put("Descricao", descricao));
        LeitorRespostaAdn.Resultado leitura = leitor.ler(JSON.writeValueAsBytes(raiz));

        Desfecho d = tradutor.deLeitura(400, leitura);

        assertThat(d.toString()).doesNotContain(descricao);
    }

    @Provide
    Arbitrary<String> descricoes() {
        return Arbitraries.strings().alpha().ofMinLength(8).ofMaxLength(40).map(s -> "DESC-" + s);
    }
}
