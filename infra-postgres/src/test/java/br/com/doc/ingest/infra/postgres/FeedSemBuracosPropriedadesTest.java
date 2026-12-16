package br.com.doc.ingest.infra.postgres;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.ShrinkingMode;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.lifecycle.BeforeTry;

import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Feed sem buracos com escritores concorrentes e leitores intercalados (CLAUDE.md §11.3, §15 item 2, inv. 11):
 * com o {@link SequenciadorFeed}, todo leitor de {@code desde=N} vê exatamente o feed final do seu tenant,
 * em {@code seq} estritamente crescente e sem repetição; o {@code seq} global é 1..total; e cada mudança
 * (chave de idempotência) vira um item só, mesmo republicada.
 *
 * <p>{@code ShrinkingMode.OFF}: uma corrida não se reproduz pela semente; encolher só repetiria rodadas lentas e
 * disputaria o schema com a propriedade seguinte (ver {@link CatalogoPropriedadesTest}).
 */
class FeedSemBuracosPropriedadesTest {

    private static CorridaFeed corrida;

    private static synchronized CorridaFeed corrida() {
        if (corrida == null) {
            corrida = new CorridaFeed("feed_sem_buracos");
        }
        return corrida;
    }

    @BeforeTry
    void limpa() {
        corrida().limpar();
    }

    @Property(tries = 10, shrinking = ShrinkingMode.OFF)
    void leitoresIntercaladosNuncaPulamItem(@ForAll @IntRange(min = 2, max = 8) int escritores,
                                            @ForAll @IntRange(min = 2, max = 30) int mensagens,
                                            @ForAll @IntRange(min = 1, max = 3) int leitoresPorTenant,
                                            @ForAll long semente) throws InterruptedException {
        var resultado = corrida().rodar(new SequenciadorFeed(corrida().app), escritores, mensagens,
                leitoresPorTenant, semente);

        assertThat(resultado.leiturasErradas()).as("leitores que pularam, repetiram ou desordenaram item").isEmpty();
        assertThat(resultado.seqGlobal()).as("seq global sem buraco")
                .containsExactlyElementsOf(LongStream.rangeClosed(1, resultado.distintas()).boxed().toList());
        assertThat(resultado.finalPorTenant().get(0).size() + resultado.finalPorTenant().get(1).size())
                .isEqualTo(resultado.distintas());
    }
}
