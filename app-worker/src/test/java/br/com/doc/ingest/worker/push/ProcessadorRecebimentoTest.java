package br.com.doc.ingest.worker.push;

import br.com.doc.ingest.adapter.fake.BlobStoreEmMemoria;
import br.com.doc.ingest.domain.blob.BlobIndisponivelException;
import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.blob.Sha256;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import br.com.doc.ingest.domain.push.RejeicaoRecebimento;
import br.com.doc.ingest.domain.push.ResultadosRecebimento;
import br.com.doc.ingest.push.LimitesPush;
import br.com.doc.ingest.push.RaizPush;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProcessadorRecebimentoTest {

    private static final long TENANT = 7;
    private static final Instant AGORA = Instant.parse("2026-12-11T12:00:00Z");
    private static final long MIB = 1024L * 1024L;
    /** Limites pequenos para a bomba caber no teste sem gerar 200 MiB. */
    private static final LimitesPush LIMITES = new LimitesPush(50 * MIB, 64 * 1024, 64, 100, 2 * MIB, 100, 64 * 1024);

    private static final String RES_NFE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <resNFe xmlns="http://www.portalfiscal.inf.br/nfe" versao="1.01">\
            <chNFe>35261022222222000191550010000001231000001230</chNFe></resNFe>""";
    private static final String PROC_EVENTO = """
            <procEventoNFe xmlns="http://www.portalfiscal.inf.br/nfe" versao="1.00"><evento/></procEventoNFe>""";

    private final BlobStoreEmMemoria blobs = new BlobStoreEmMemoria();
    private final ResultadosFake resultados = new ResultadosFake();
    private final ProcessadorRecebimento processador = new ProcessadorRecebimento(
            blobs, resultados, LIMITES, Clock.fixed(AGORA, ZoneOffset.UTC));
    private long proximoId = 100;

    @Test
    void xmlComDoctypeERejeitadoComoInseguro() {
        var xml = """
                <?xml version="1.0"?>
                <!DOCTYPE resNFe [<!ENTITY x SYSTEM "file:///etc/passwd">]>
                <resNFe versao="1.01">&x;</resNFe>""";
        var msg = enviar("nota.xml", utf8(xml));

        var r = processador.processar(msg);

        assertThat(r).isEqualTo(new ResultadoProcessamentoPush.Rejeitado("XML_INSEGURO"));
        assertThat(resultados.gravadas).containsExactly(
                new RejeicaoRecebimento(TENANT, idDe(msg), "XML_INSEGURO", AGORA));
    }

    @Test
    void zipBombaERejeitada() throws IOException {
        var msg = enviar("lote.zip", zip(List.of(new Entrada("zeros.xml", new byte[(int) (3 * MIB)]))));

        assertThat(processador.processar(msg)).isEqualTo(new ResultadoProcessamentoPush.Rejeitado("ZIP_BOMBA"));
        assertThat(resultados.gravadas).extracting(RejeicaoRecebimento::motivo).containsExactly("ZIP_BOMBA");
    }

    @Test
    void raizDesconhecidaERejeitadaEOBrutoFicaNoBlob() {
        var corpo = utf8("<CompNfse versao=\"1.00\"><x/></CompNfse>");
        var msg = enviar("nfse.xml", corpo);

        assertThat(processador.processar(msg))
                .isEqualTo(new ResultadoProcessamentoPush.Rejeitado("RAIZ_DESCONHECIDA"));
        assertThat(resultados.gravadas).extracting(RejeicaoRecebimento::motivo).containsExactly("RAIZ_DESCONHECIDA");
        assertThat(blobs.ler(new BlobRef(chaveDe(corpo), Sha256.hex(corpo)))).contains(corpo);
    }

    @Test
    void xmlValidoNaoGravaResultadoEDevolveOItemClassificado() {
        var msg = enviar("res.xml", utf8(RES_NFE));

        var r = processador.processar(msg);

        assertThat(resultados.gravadas).isEmpty();
        assertThat(r).isInstanceOfSatisfying(ResultadoProcessamentoPush.Classificado.class, c -> {
            assertThat(c.tenantId()).isEqualTo(TENANT);
            assertThat(c.recebimentoId()).isEqualTo(idDe(msg));
            assertThat(c.itens()).singleElement().satisfies(i -> {
                assertThat(i.item().nome()).isEqualTo("arquivo");
                assertThat(i.raiz()).isEqualTo(RaizPush.RES_NFE);
                assertThat(i.schema()).isEqualTo("resNFe_v1.01");
            });
        });
    }

    @Test
    void zipValidoDevolveCadaItemComNomeInterno() throws IOException {
        var msg = enviar("lote.zip", zip(List.of(
                new Entrada("a/res.xml", utf8(RES_NFE)), new Entrada("b/evento.xml", utf8(PROC_EVENTO)))));

        var r = processador.processar(msg);

        assertThat(resultados.gravadas).isEmpty();
        assertThat(r).isInstanceOfSatisfying(ResultadoProcessamentoPush.Classificado.class, c ->
                assertThat(c.itens()).extracting(i -> i.item().nome() + "=" + i.schema())
                        .containsExactly("a/res.xml=resNFe_v1.01", "b/evento.xml=procEventoNFe_v1.00"));
    }

    @Test
    void zipComUmItemRuimRejeitaOPacoteInteiro() throws IOException {
        var msg = enviar("lote.zip", zip(List.of(
                new Entrada("res.xml", utf8(RES_NFE)), new Entrada("ruim.xml", utf8("<a><b></a>")))));

        assertThat(processador.processar(msg))
                .isEqualTo(new ResultadoProcessamentoPush.Rejeitado("XML_MALFORMADO"));
    }

    @Test
    void xmlAcimaDoLimitePorItemERejeitado() {
        var grande = "<resNFe versao=\"1.01\">" + "x".repeat((int) LIMITES.maxBytesXml()) + "</resNFe>";
        var msg = enviar("grande.xml", utf8(grande));

        assertThat(processador.processar(msg)).isEqualTo(new ResultadoProcessamentoPush.Rejeitado("XML_GRANDE"));
    }

    @Test
    void reprocessarAMesmaMensagemNaoDuplicaResultado() {
        var msg = enviar("nota.xml", utf8("<!DOCTYPE a><a/>"));

        processador.processar(msg);
        processador.processar(msg);

        assertThat(resultados.gravadas).hasSize(1);
    }

    @Test
    void blobAusenteLancaRetentavelSemGravarResultado() {
        var corpo = utf8(RES_NFE);
        var msg = mensagem(++proximoId, new BlobRef(chaveDe(corpo), Sha256.hex(corpo)));

        assertThatThrownBy(() -> processador.processar(msg))
                .isInstanceOfSatisfying(BlobIndisponivelException.class, e -> assertThat(e.retentavel()).isTrue());
        assertThat(resultados.gravadas).isEmpty();
    }

    @Test
    void payloadInvalidoNaoEcoaConteudo() {
        var msg = new MensagemOutbox(ProcessadorRecebimento.TOPICO, "7", 1, "recebimento:1",
                "{\"segredo\":\"cpf-12345678909\"}");

        assertThatThrownBy(() -> processador.processar(msg))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("12345678909");
    }

    @Test
    void outroTopicoERecusado() {
        var msg = new MensagemOutbox("docs.coletados", "x", 1, "idem", "{}");

        assertThatThrownBy(() -> processador.processar(msg)).isInstanceOf(IllegalArgumentException.class);
    }

    // ---------------------------------------------------------------- apoio

    private MensagemOutbox enviar(String nome, byte[] corpo) {
        var ref = blobs.gravar(chaveDe(corpo), corpo, Sha256.hex(corpo));
        return mensagem(++proximoId, ref);
    }

    private static String chaveDe(byte[] corpo) {
        return "raw/push/" + TENANT + "/2026/12/11/" + Sha256.hex(corpo) + ".bin";
    }

    /** Mesmo formato do payload gravado pelo {@code JdbiRecebimentos}. */
    private static MensagemOutbox mensagem(long id, BlobRef ref) {
        String payload = "{\"recebimento_id\":" + id + ",\"tenant_id\":" + TENANT + ",\"canal\":\"AGENTE\""
                + ",\"sha256\":\"" + ref.sha256() + "\",\"blob_chave\":\"" + ref.chave() + "\"}";
        return new MensagemOutbox("push.recebidos", Long.toString(TENANT), 1, "recebimento:" + id, payload);
    }

    private static long idDe(MensagemOutbox m) {
        return Long.parseLong(m.chaveIdempotencia().substring("recebimento:".length()));
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private record Entrada(String nome, byte[] bytes) {
    }

    private static byte[] zip(List<Entrada> entradas) throws IOException {
        var saida = new ByteArrayOutputStream();
        try (var z = new ZipOutputStream(saida)) {
            for (var e : entradas) {
                z.putNextEntry(new ZipEntry(e.nome()));
                z.write(e.bytes());
                z.closeEntry();
            }
        }
        return saida.toByteArray();
    }

    /** Fake idempotente por recebimento, como o {@code unique} que a implementação real terá. */
    private static final class ResultadosFake implements ResultadosRecebimento {
        final List<RejeicaoRecebimento> gravadas = new ArrayList<>();
        private final Set<Long> rejeitados = new HashSet<>();

        @Override
        public boolean rejeitar(RejeicaoRecebimento rejeicao) {
            if (!rejeitados.add(rejeicao.recebimentoId())) {
                return false;
            }
            gravadas.add(rejeicao);
            return true;
        }
    }
}
