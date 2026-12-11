package br.com.doc.ingest.push;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

class DescompactadorZipTest {

    private static final int MIB = 1024 * 1024;

    private final DescompactadorZip descompactador = new DescompactadorZip(LimitesPush.PADRAO);

    @Test
    void padroesDaDa73() {
        LimitesPush p = LimitesPush.PADRAO;
        assertThat(p.maxBytesCorpo()).isEqualTo(50L * MIB);
        assertThat(p.maxBytesXml()).isEqualTo(5L * MIB);
        assertThat(p.limiteProfundidade()).isEqualTo(64);
        assertThat(p.maxEntradas()).isEqualTo(10_000);
        assertThat(p.maxTotalDescompactado()).isEqualTo(200L * MIB);
        assertThat(p.maxRazao()).isEqualTo(100);
        assertThat(p.limiarRazao()).isEqualTo(1L * MIB);
    }

    @Test
    void zipComDoisXmlsViraDoisItensComNomeInterno() {
        byte[] zip = zip(entrada("a/nota1.xml", bytes("<nfeProc/>")), entrada("nota2.xml", bytes("<resNFe/>")));

        ConteudoPush conteudo = descompactador.descompactar("lote.zip", zip);

        assertThat(conteudo).isInstanceOf(ConteudoPush.Itens.class);
        var itens = ((ConteudoPush.Itens) conteudo).itens();
        assertThat(itens).extracting(ItemPush::nome).containsExactly("a/nota1.xml", "nota2.xml");
        assertThat(itens.get(0).bytes()).isEqualTo(bytes("<nfeProc/>"));
        assertThat(itens.get(1).bytes()).isEqualTo(bytes("<resNFe/>"));
    }

    @Test
    void arquivoQueNaoEZipViraItemUnicoComONomeOriginal() {
        byte[] xml = bytes("<nfeProc versao=\"4.00\"/>");

        ConteudoPush conteudo = descompactador.descompactar("nota.xml", xml);

        assertThat(conteudo).isInstanceOf(ConteudoPush.Itens.class);
        var itens = ((ConteudoPush.Itens) conteudo).itens();
        assertThat(itens).hasSize(1);
        assertThat(itens.get(0).nome()).isEqualTo("nota.xml");
        assertThat(itens.get(0).bytes()).isEqualTo(xml);
    }

    @Test
    void diretoriosSaoIgnorados() {
        byte[] zip = zip(entrada("pasta/", null), entrada("pasta/nota.xml", bytes("<nfeProc/>")));

        var itens = ((ConteudoPush.Itens) descompactador.descompactar("lote.zip", zip)).itens();

        assertThat(itens).extracting(ItemPush::nome).containsExactly("pasta/nota.xml");
    }

    @Test
    void entradasAcimaDoMaximoSaoRejeitadas() {
        var limites = limites(3, 200L * MIB);
        byte[] zip = zip(entrada("1.xml", bytes("<a/>")), entrada("2.xml", bytes("<a/>")),
                entrada("3.xml", bytes("<a/>")), entrada("4.xml", bytes("<a/>")));

        assertThat(new DescompactadorZip(limites).descompactar("lote.zip", zip))
                .isEqualTo(new ConteudoPush.Rejeitado(MotivoRejeicaoPush.ZIP_ENTRADAS));
    }

    @Test
    void exatamenteNoMaximoDeEntradasEAceito() {
        var limites = limites(2, 200L * MIB);
        byte[] zip = zip(entrada("1.xml", bytes("<a/>")), entrada("2.xml", bytes("<a/>")));

        assertThat(new DescompactadorZip(limites).descompactar("lote.zip", zip))
                .isInstanceOf(ConteudoPush.Itens.class);
    }

    @Test
    void somaDescompactadaAcimaDoTotalERejeitadaComoBomba() {
        // Conteúdo aleatório (razão ~1): só o teto total pode barrar.
        var limites = limites(10_000, 1L * MIB);
        byte[] zip = zip(entrada("1.bin", aleatorio(600 * 1024, 1)), entrada("2.bin", aleatorio(600 * 1024, 2)));

        assertThat(new DescompactadorZip(limites).descompactar("lote.zip", zip))
                .isEqualTo(new ConteudoPush.Rejeitado(MotivoRejeicaoPush.ZIP_BOMBA));
    }

    @Test
    void bombaDeZerosComPadroesERejeitadaPelaRazao() {
        // ~300 MiB de zeros comprimidos, gerados aqui e nunca commitados.
        byte[] bomba = zipDeZeros("zeros.xml", 300L * MIB);
        assertThat(bomba.length).isLessThan(2 * MIB);

        assertThat(descompactador.descompactar("bomba.zip", bomba))
                .isEqualTo(new ConteudoPush.Rejeitado(MotivoRejeicaoPush.ZIP_BOMBA));
    }

    @Test
    void razaoAltaAbaixoDoLimiarEAceita() {
        byte[] zeros = new byte[512 * 1024];

        assertThat(descompactador.descompactar("lote.zip", zip(entrada("pequeno.xml", zeros))))
                .isInstanceOf(ConteudoPush.Itens.class);
    }

    @Test
    void zipDentroDeZipERejeitado() {
        byte[] interno = zip(entrada("nota.xml", bytes("<nfeProc/>")));
        byte[] externo = zip(entrada("interno.zip", interno));

        assertThat(descompactador.descompactar("lote.zip", externo))
                .isEqualTo(new ConteudoPush.Rejeitado(MotivoRejeicaoPush.ZIP_ANINHADO));
    }

    @Test
    void zipCorrompidoERejeitadoComoInvalido() {
        byte[] zip = zip(entrada("nota.xml", aleatorio(64 * 1024, 3)));
        byte[] truncado = Arrays.copyOf(zip, zip.length / 2);

        assertThat(descompactador.descompactar("lote.zip", truncado))
                .isEqualTo(new ConteudoPush.Rejeitado(MotivoRejeicaoPush.ZIP_INVALIDO));
    }

    @Test
    void soOMagicSemEntradaValidaERejeitadoComoInvalido() {
        byte[] lixo = {'P', 'K', 3, 4, 0, 0, 0};

        assertThat(descompactador.descompactar("lote.zip", lixo))
                .isEqualTo(new ConteudoPush.Rejeitado(MotivoRejeicaoPush.ZIP_INVALIDO));
    }

    // ---- apoio ----

    private static LimitesPush limites(int maxEntradas, long maxTotal) {
        LimitesPush p = LimitesPush.PADRAO;
        return new LimitesPush(p.maxBytesCorpo(), p.maxBytesXml(), p.limiteProfundidade(),
                maxEntradas, maxTotal, p.maxRazao(), p.limiarRazao());
    }

    private record Entrada(String nome, byte[] conteudo) {
    }

    private static Entrada entrada(String nome, byte[] conteudo) {
        return new Entrada(nome, conteudo);
    }

    private static byte[] zip(Entrada... entradas) {
        var saida = new ByteArrayOutputStream();
        try (var zos = new ZipOutputStream(saida)) {
            for (Entrada e : entradas) {
                zos.putNextEntry(new ZipEntry(e.nome()));
                if (e.conteudo() != null) {
                    zos.write(e.conteudo());
                }
                zos.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return saida.toByteArray();
    }

    private static byte[] zipDeZeros(String nome, long total) {
        var saida = new ByteArrayOutputStream();
        byte[] bloco = new byte[MIB];
        try (var zos = new ZipOutputStream(saida)) {
            zos.setLevel(9);
            zos.putNextEntry(new ZipEntry(nome));
            for (long escrito = 0; escrito < total; escrito += bloco.length) {
                zos.write(bloco);
            }
            zos.closeEntry();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return saida.toByteArray();
    }

    private static byte[] aleatorio(int tamanho, long semente) {
        byte[] b = new byte[tamanho];
        new Random(semente).nextBytes(b);
        return b;
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
