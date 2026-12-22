package br.com.doc.ingest.adapter.nfse.doc;

import br.com.doc.ingest.domain.model.Nsu;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.zip.GZIPOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Decoder do ArquivoXml do ADN (base64 + gzip)")
class ArquivoXmlDecoderTest {

    private static final Nsu NSU = new Nsu(42);

    private final ArquivoXmlDecoder decoder = new ArquivoXmlDecoder();

    static byte[] gzip(byte[] bytes) throws IOException {
        ByteArrayOutputStream saida = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(saida)) {
            gz.write(bytes);
        }
        return saida.toByteArray();
    }

    static String gzipBase64(byte[] bytes) throws IOException {
        return Base64.getEncoder().encodeToString(gzip(bytes));
    }

    @Test
    void decodificaBase64GzipDevolveOsBytesOriginais() throws IOException {
        byte[] xml = "<NFSe><infNFSe Id=\"NFS1\"/></NFSe>".getBytes(StandardCharsets.UTF_8);
        assertThat(decoder.decodificar(NSU, gzipBase64(xml))).isEqualTo(xml);
    }

    @Test
    void aceitaBase64ComQuebrasDeLinha() throws IOException {
        byte[] xml = "<NFSe>um conteúdo um pouco mais longo para quebrar</NFSe>".getBytes(StandardCharsets.UTF_8);
        String comQuebras = Base64.getMimeEncoder(16, "\r\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(gzip(xml));
        assertThat(decoder.decodificar(NSU, comQuebras)).isEqualTo(xml);
    }

    @Test
    void base64InvalidoLancaArquivoXmlInvalido() {
        assertThatThrownBy(() -> decoder.decodificar(NSU, "@@@não-é-base64@@@"))
                .isInstanceOf(ArquivoXmlInvalidoException.class);
    }

    @Test
    void gzipCorrompidoLancaArquivoXmlInvalido() throws IOException {
        String semGzip = Base64.getEncoder().encodeToString("isto não é gzip".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> decoder.decodificar(NSU, semGzip))
                .isInstanceOf(ArquivoXmlInvalidoException.class);

        byte[] truncado = java.util.Arrays.copyOf(gzip(new byte[200]), 12);
        assertThatThrownBy(() -> decoder.decodificar(NSU, Base64.getEncoder().encodeToString(truncado)))
                .isInstanceOf(ArquivoXmlInvalidoException.class);
    }

    @Test
    void conteudoVazioLancaArquivoXmlInvalido() {
        for (String conteudo : new String[]{null, "", "  \r\n "}) {
            assertThatThrownBy(() -> decoder.decodificar(NSU, conteudo))
                    .isInstanceOf(ArquivoXmlInvalidoException.class);
        }
    }

    @Test
    void gzipQueDescompactaParaNadaLancaArquivoXmlInvalido() throws IOException {
        assertThatThrownBy(() -> decoder.decodificar(NSU, gzipBase64(new byte[0])))
                .isInstanceOf(ArquivoXmlInvalidoException.class);
    }

    @Test
    void acimaDoTetoEhRejeitadoSemLerTudo() throws IOException {
        ArquivoXmlDecoder limitado = new ArquivoXmlDecoder(1024);
        assertThatThrownBy(() -> limitado.decodificar(NSU, gzipBase64(new byte[1025])))
                .isInstanceOf(ArquivoXmlInvalidoException.class)
                .hasMessageContaining("42")
                .hasMessageContaining("limite");
    }

    @Test
    void bombaDeGzipEhInterrompidaNoTeto() throws IOException {
        // 64 MiB de zeros comprimem para ~64 KiB; o teto de 1 MiB corta a leitura.
        ByteArrayOutputStream saida = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(saida)) {
            byte[] bloco = new byte[1024 * 1024];
            for (int i = 0; i < 64; i++) {
                gz.write(bloco);
            }
        }
        ArquivoXmlDecoder limitado = new ArquivoXmlDecoder(1024 * 1024);
        assertThatThrownBy(() -> limitado.decodificar(NSU,
                Base64.getEncoder().encodeToString(saida.toByteArray())))
                .isInstanceOf(ArquivoXmlInvalidoException.class)
                .hasMessageContaining("limite");
    }

    @Test
    void exatamenteNoTetoEhAceito() throws IOException {
        ArquivoXmlDecoder limitado = new ArquivoXmlDecoder(1024);
        assertThat(limitado.decodificar(NSU, gzipBase64(new byte[1024]))).hasSize(1024);
    }

    @Test
    void tetoPadraoEh16MiB() {
        assertThat(ArquivoXmlDecoder.TETO_PADRAO_BYTES).isEqualTo(16 * 1024 * 1024);
        assertThat(new ArquivoXmlDecoder().tetoBytes()).isEqualTo(16 * 1024 * 1024);
    }

    @Test
    void tetoNaoPositivoEhRecusado() {
        assertThatThrownBy(() -> new ArquivoXmlDecoder(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ArquivoXmlDecoder(-1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void mensagemDeErroNaoTrazConteudo() {
        String segredo = Base64.getEncoder().encodeToString("SEGREDO-CONTEUDO".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> decoder.decodificar(NSU, segredo))
                .isInstanceOf(ArquivoXmlInvalidoException.class)
                .hasMessageContaining("42")
                .hasMessageNotContaining(segredo)
                .hasMessageNotContaining("SEGREDO");
    }
}
