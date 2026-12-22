package br.com.doc.ingest.adapter.nfse.mapping;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.doc.ingest.adapter.nfse.json.LeitorRespostaAdn.Invalida;
import br.com.doc.ingest.adapter.nfse.json.LeitorRespostaAdn.ItemLote;
import br.com.doc.ingest.adapter.nfse.json.LeitorRespostaAdn.Valida;
import br.com.doc.ingest.adapter.nfse.transporte.ResultadoHttp.FalhaTransporte;
import br.com.doc.ingest.adapter.nfse.transporte.ResultadoHttp.Motivo;
import br.com.doc.ingest.adapter.nfse.transporte.ResultadoHttp.RespostaHttp;
import br.com.doc.ingest.domain.adapter.Desfecho;
import br.com.doc.ingest.domain.model.Nsu;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Tradução de transporte/HTTP/corpo do ADN para Desfecho (DA-125; FONTES §16.1; inv. 4 e 13). */
class TradutorRespostaAdnTest {

    private static final Duration CINCO_MIN = Duration.ofMinutes(5);
    private static final byte[] CORPO = "{\"x\":\"SEGREDO-XYZ\"}".getBytes(StandardCharsets.UTF_8);
    private static final ItemLote ITEM = new ItemLote(new Nsu(7), "NFSE", "H4sI");

    private final TradutorRespostaAdn tradutor = new TradutorRespostaAdn();

    private static Valida erros(String... codigos) {
        return new Valida(List.of(), List.of(codigos));
    }

    // ---- transporte / HTTP ----

    @ParameterizedTest
    @EnumSource(Motivo.class)
    void falhaDeTransporteEhTemporaria(Motivo motivo) {
        assertThat(tradutor.deTransporte(new FalhaTransporte(motivo)))
                .contains(new Desfecho.IndisponivelTemporario(CINCO_MIN));
    }

    @ParameterizedTest
    @ValueSource(ints = {408, 429, 500, 502, 503, 504, 301, 302, 304, 100})
    void http408_429_5xx_3xxSaoTemporarios(int status) {
        assertThat(tradutor.deTransporte(new RespostaHttp(status, CORPO)))
                .contains(new Desfecho.IndisponivelTemporario(CINCO_MIN));
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void http401e403SaoErroDeAutenticacao(int status) {
        assertThat(tradutor.deTransporte(new RespostaHttp(status, CORPO)))
                .get().isInstanceOf(Desfecho.ErroAutenticacao.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 204, 400, 404, 405, 422})
    void http2xxEOutro4xxSeguemParaOCorpo(int status) {
        // 404/400 é resultado de negócio no ADN: o corpo decide (FONTES §16.1)
        assertThat(tradutor.deTransporte(new RespostaHttp(status, CORPO))).isEmpty();
    }

    // ---- corpo: códigos E* ----

    @ParameterizedTest
    @ValueSource(ints = {404, 200, 400})
    void e2220EhVazio(int status) {
        assertThat(tradutor.deLeitura(status, erros("E2220"))).isEqualTo(new Desfecho.Vazio());
    }

    @ParameterizedTest
    @ValueSource(strings = {"E2210", "E2211", "E2212", "E2213"})
    void certificadoInvalidoEhErroDeAutenticacao(String codigo) {
        assertThat(tradutor.deLeitura(400, erros(codigo))).isInstanceOf(Desfecho.ErroAutenticacao.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"E2214", "E999"})
    void lcrEFalhaNaoTratadaSaoTemporarios(String codigo) {
        assertThat(tradutor.deLeitura(400, erros(codigo)))
                .isEqualTo(new Desfecho.IndisponivelTemporario(CINCO_MIN));
    }

    @ParameterizedTest
    @ValueSource(strings = {"E2243", "E2244", "E2245", "E2246", "E2247", "E2230", "E2240", "E2241"})
    void configuracaoEInesperadosNoLoteSaoDefinitivos(String codigo) {
        assertThat(tradutor.deLeitura(400, erros(codigo))).isInstanceOf(Desfecho.IndisponivelDefinitivo.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"E2215", "E0000", "X", "e2220", "E2220 extra"})
    void codigoDesconhecidoEhTemporarioDeCincoMinutos(String codigo) {
        assertThat(tradutor.deLeitura(400, erros(codigo)))
                .isEqualTo(new Desfecho.IndisponivelTemporario(CINCO_MIN));
    }

    @Test
    void nenhumCodigoLevaALimiteAtingido() {
        for (String c : List.of("E2210", "E2214", "E2220", "E2245", "E999", "E9999")) {
            assertThat(tradutor.deLeitura(400, erros(c))).isNotInstanceOf(Desfecho.LimiteAtingido.class);
        }
    }

    // ---- corpo: vários erros, vence o mais grave ----

    @Test
    void autenticacaoVenceDefinitivoTemporarioEVazio() {
        assertThat(tradutor.deLeitura(400, erros("E2220", "E999", "E2245", "E2211")))
                .isInstanceOf(Desfecho.ErroAutenticacao.class);
    }

    @Test
    void definitivoVenceTemporarioEVazio() {
        assertThat(tradutor.deLeitura(400, erros("E2220", "E999", "E2246")))
                .isInstanceOf(Desfecho.IndisponivelDefinitivo.class);
    }

    @Test
    void temporarioVenceVazio() {
        assertThat(tradutor.deLeitura(404, erros("E2220", "E2215")))
                .isEqualTo(new Desfecho.IndisponivelTemporario(CINCO_MIN));
    }

    @Test
    void erroVenceItensNoMesmoCorpo() {
        assertThat(tradutor.deLeitura(200, new Valida(List.of(ITEM), List.of("E999"))))
                .isEqualTo(new Desfecho.IndisponivelTemporario(CINCO_MIN));
    }

    // ---- corpo sem erros ----

    @Test
    void http2xxSemErrosComLoteEhOk() {
        assertThat(tradutor.deLeitura(200, new Valida(List.of(ITEM), List.of()))).isEqualTo(new Desfecho.Ok());
    }

    @Test
    void http2xxSemErrosESemItensEhVazio() {
        assertThat(tradutor.deLeitura(200, new Valida(List.of(), List.of()))).isEqualTo(new Desfecho.Vazio());
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 404})
    void http4xxSemCodigoNoCorpoEhTemporario(int status) {
        // 404 de rota (ex.: {"message":"not found"}) não pode virar Vazio
        assertThat(tradutor.deLeitura(status, new Valida(List.of(), List.of())))
                .isEqualTo(new Desfecho.IndisponivelTemporario(CINCO_MIN));
        assertThat(tradutor.deLeitura(status, new Valida(List.of(ITEM), List.of())))
                .isEqualTo(new Desfecho.IndisponivelTemporario(CINCO_MIN));
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 400, 404})
    void corpoInvalidoEhTemporario(int status) {
        assertThat(tradutor.deLeitura(status, new Invalida("JSON ilegível ou acima dos limites")))
                .isEqualTo(new Desfecho.IndisponivelTemporario(CINCO_MIN));
    }

    // ---- inv. 13 ----

    @Test
    void motivoNaoCarregaDescricaoDoServidor() {
        // a Descricao nem chega ao tradutor; o código desconhecido também não vai para o motivo
        Desfecho d = tradutor.deLeitura(400, erros("SEGREDO-XYZ"));
        assertThat(d.toString()).doesNotContain("SEGREDO-XYZ");
        Desfecho a = tradutor.deLeitura(400, erros("E2211"));
        assertThat(((Desfecho.ErroAutenticacao) a).motivo()).contains("E2211").doesNotContain("SEGREDO");
    }
}
