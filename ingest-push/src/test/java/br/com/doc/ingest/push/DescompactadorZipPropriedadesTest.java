package br.com.doc.ingest.push;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Zip bomb (inv. 9): com o teto de bytes descompactados, a soma só é aceita se couber; senão o pacote é
 * rejeitado, e nenhum item aceito jamais excede o teto (a leitura para no bloco em que o teto estoura).
 */
class DescompactadorZipPropriedadesTest {

    private static final long TETO = 64 * 1024;
    // limiar de razão enorme: aqui só o teto de soma está em jogo; dados aleatórios não comprimem
    private static final LimitesPush LIMITES = new LimitesPush(1L << 30, 1L << 30, 64, 100, TETO, 100, 1L << 40);

    @Provide
    Arbitrary<List<Integer>> tamanhos() {
        return Arbitraries.integers().between(0, 40_000).list().ofMinSize(1).ofMaxSize(6);
    }

    @Property
    void somaAcimaDoTetoRejeitaESomaDentroAceita(@ForAll("tamanhos") List<Integer> tamanhos,
                                                 @ForAll long semente) throws IOException {
        Random rnd = new Random(semente);
        var bos = new ByteArrayOutputStream();
        long soma = 0;
        try (var zip = new ZipOutputStream(bos)) {
            int i = 0;
            for (int t : tamanhos) {
                byte[] dados = new byte[t];
                rnd.nextBytes(dados);
                // evita que um bloco aleatório comece com o magic de ZIP (aninhamento) sem querer
                if (t >= 4) {
                    dados[0] = '<';
                }
                zip.putNextEntry(new ZipEntry("f" + i++ + ".xml"));
                zip.write(dados);
                zip.closeEntry();
                soma += t;
            }
        }

        ConteudoPush r = new DescompactadorZip(LIMITES).descompactar("x.zip", bos.toByteArray());

        if (soma > TETO) {
            assertThat(r).isEqualTo(new ConteudoPush.Rejeitado(MotivoRejeicaoPush.ZIP_BOMBA));
        } else {
            assertThat(r).isInstanceOf(ConteudoPush.Itens.class);
            long lido = ((ConteudoPush.Itens) r).itens().stream().mapToLong(it -> it.bytes().length).sum();
            assertThat(lido).isEqualTo(soma).isLessThanOrEqualTo(TETO);
        }
    }
}
