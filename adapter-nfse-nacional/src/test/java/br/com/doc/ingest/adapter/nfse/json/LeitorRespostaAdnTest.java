package br.com.doc.ingest.adapter.nfse.json;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.doc.ingest.adapter.nfse.json.LeitorRespostaAdn.Invalida;
import br.com.doc.ingest.adapter.nfse.json.LeitorRespostaAdn.ItemLote;
import br.com.doc.ingest.adapter.nfse.json.LeitorRespostaAdn.Resultado;
import br.com.doc.ingest.adapter.nfse.json.LeitorRespostaAdn.Valida;
import br.com.doc.ingest.domain.model.Nsu;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Leitura do JSON do ADN (formato [VALIDAR] FONTES §16.2; erros conforme §16.1). */
class LeitorRespostaAdnTest {

    private final LeitorRespostaAdn leitor = new LeitorRespostaAdn();

    @Test
    void loteDeSucessoViraValidaComItensEmOrdemESemErros() {
        Resultado r = leitor.ler(fixture("lote-3-docs.json"));

        assertThat(r).isInstanceOf(Valida.class);
        Valida v = (Valida) r;
        assertThat(v.erros()).isEmpty();
        assertThat(v.itens()).extracting(ItemLote::nsu)
                .containsExactly(new Nsu(101), new Nsu(102), new Nsu(103));
        assertThat(v.itens()).extracting(ItemLote::tipoDocumento)
                .containsExactly("NFSE", "NFSE", "EVENTO");
        assertThat(v.itens().get(0).arquivoXml())
                .isEqualTo("H4sIAAAAAAAAA7PxcwtOVfBMsVUCMgwMDJX07QCVtWRcEwAAAA==");
    }

    @Test
    void semLoteNemErrosViraValidaVazia() {
        Valida v = (Valida) leitor.ler(fixture("sem-lote.json"));

        assertThat(v.itens()).isEmpty();
        assertThat(v.erros()).isEmpty();
    }

    @Test
    void errosViramSoCodigosSemADescricao() {
        Valida v = (Valida) leitor.ler(fixture("erro-e2245.json"));

        assertThat(v.erros()).containsExactly("E2245");
        assertThat(v.itens()).isEmpty();
        assertThat(v.toString()).doesNotContain("DESCRICAO-SECRETA-DO-SERVIDOR");
    }

    @Test
    void e2220ComLoteVazio() {
        Valida v = (Valida) leitor.ler(fixture("erro-e2220.json"));

        assertThat(v.erros()).containsExactly("E2220");
        assertThat(v.itens()).isEmpty();
    }

    @Test
    void variosErrosMantemOrdemECamposDesconhecidosSaoIgnorados() {
        Valida v = (Valida) leitor.ler(fixture("erro-varios.json"));

        assertThat(v.erros()).containsExactly("E2246", "E999");
    }

    @Test
    void tipoDocumentoAusenteViraTextoVazio() {
        Valida v = (Valida) leitor.ler(json("{\"LoteDFe\":[{\"NSU\":5,\"ArquivoXml\":\"QQ==\"}]}"));

        assertThat(v.itens()).singleElement().satisfies(i -> {
            assertThat(i.nsu()).isEqualTo(new Nsu(5));
            assertThat(i.tipoDocumento()).isEmpty();
        });
    }

    @Test
    void jsonMalformadoEhInvalida() {
        assertThat(leitor.ler(fixture("malformado.json"))).isInstanceOf(Invalida.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "   ",
            "[]",
            "\"texto\"",
            "42",
            "null",
            "{\"LoteDFe\":{}}",
            "{\"LoteDFe\":[1]}",
            "{\"LoteDFe\":[{\"ArquivoXml\":\"QQ==\"}]}",
            "{\"LoteDFe\":[{\"NSU\":\"abc\",\"ArquivoXml\":\"QQ==\"}]}",
            "{\"LoteDFe\":[{\"NSU\":1.5,\"ArquivoXml\":\"QQ==\"}]}",
            "{\"LoteDFe\":[{\"NSU\":-1,\"ArquivoXml\":\"QQ==\"}]}",
            "{\"LoteDFe\":[{\"NSU\":null,\"ArquivoXml\":\"QQ==\"}]}",
            "{\"LoteDFe\":[{\"NSU\":1}]}",
            "{\"LoteDFe\":[{\"NSU\":1,\"ArquivoXml\":null}]}",
            "{\"LoteDFe\":[{\"NSU\":1,\"ArquivoXml\":7}]}",
            "{\"Erros\":{}}",
            "{\"Erros\":[{\"Descricao\":\"sem codigo\"}]}",
            "{\"Erros\":[\"E2220\"]}",
            "{\"Erros\":[]} lixo"
    })
    void estruturaInesperadaEhInvalida(String corpo) {
        assertThat(leitor.ler(json(corpo))).isInstanceOf(Invalida.class);
    }

    @Test
    void nsuComoTextoNumericoEhAceito() {
        Valida v = (Valida) leitor.ler(json("{\"LoteDFe\":[{\"NSU\":\"000000000000123\",\"ArquivoXml\":\"QQ==\"}]}"));

        assertThat(v.itens()).extracting(ItemLote::nsu).containsExactly(new Nsu(123));
    }

    @Test
    void profundidadeAcimaDoLimiteEhInvalida() {
        LeitorRespostaAdn restrito = new LeitorRespostaAdn(8, 1024);
        String fundo = "{\"a\":".repeat(20) + "1" + "}".repeat(20);

        assertThat(restrito.ler(json(fundo))).isInstanceOf(Invalida.class);
    }

    @Test
    void stringAcimaDoLimiteEhInvalida() {
        LeitorRespostaAdn restrito = new LeitorRespostaAdn(8, 1024);
        String grande = "{\"LoteDFe\":[{\"NSU\":1,\"ArquivoXml\":\"" + "A".repeat(4096) + "\"}]}";

        assertThat(restrito.ler(json(grande))).isInstanceOf(Invalida.class);
    }

    @Test
    void invalidaNaoCarregaConteudoDoCorpo() {
        Resultado r = leitor.ler(json("{\"Erros\":[{\"Descricao\":\"SEGREDO-NO-CORPO\"}]}"));

        assertThat(r).isInstanceOf(Invalida.class);
        assertThat(r.toString()).doesNotContain("SEGREDO-NO-CORPO");
    }

    @Test
    void toStringDoItemSemOBase64() {
        Valida v = (Valida) leitor.ler(fixture("lote-3-docs.json"));

        assertThat(v.itens().get(0).toString())
                .contains("101")
                .doesNotContain("H4sI");
        assertThat(v.toString()).doesNotContain("H4sI");
    }

    @Test
    void listasDoResultadoSaoImutaveis() {
        Valida v = (Valida) leitor.ler(fixture("lote-3-docs.json"));

        assertThat(v.itens()).isUnmodifiable();
        assertThat(v.erros()).isUnmodifiable();
    }

    private static byte[] json(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] fixture(String nome) {
        try (InputStream in = LeitorRespostaAdnTest.class.getResourceAsStream("/adn/" + nome)) {
            if (in == null) {
                throw new IllegalStateException("fixture ausente: " + nome);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
