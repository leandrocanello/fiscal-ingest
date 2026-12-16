package br.com.doc.ingest.domain.ledger;

import br.com.doc.ingest.domain.model.Nsu;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Propriedades do {@link PlanoRecuperacao} (E3-S11; inv. 1 e D2/D4). As faixas vêm de um ledger
 * aleatório via {@link GapCalculator}, como o {@code NsuLedger.buracos} faria no banco.
 */
class PlanoRecuperacaoPropriedadesTest {

    private static final Instant AGORA = Instant.parse("2026-12-16T12:00:00Z");
    private static final PoliticaRecuperacao LIGADA = PoliticaRecuperacao.PADRAO.comLigada(true);

    /** Cenário: NSUs conhecidos no ledger, ultNsu do cursor e vazios por NSU (horas atrás). */
    record Cenario(Set<Long> ledger, long ultNsu, Map<Nsu, List<Instant>> vazios) {

        List<FaixaNsu> faixas() {
            List<EntradaLedger> entradas = ledger.stream()
                    .map(v -> new EntradaLedger(new Nsu(v), StatusNsu.BAIXADO)).toList();
            TreeSet<Long> gaps = new TreeSet<>();
            new GapCalculator().calcular(entradas).forEach(n -> gaps.add(n.valor()));
            List<FaixaNsu> faixas = new ArrayList<>();
            Long ini = null;
            Long ant = null;
            for (long g : gaps) {
                if (ant == null || g != ant + 1) {
                    if (ini != null) faixas.add(new FaixaNsu(new Nsu(ini), new Nsu(ant)));
                    ini = g;
                }
                ant = g;
            }
            if (ini != null) faixas.add(new FaixaNsu(new Nsu(ini), new Nsu(ant)));
            return faixas;
        }
    }

    @Provide
    Arbitrary<Cenario> cenarios() {
        Arbitrary<Set<Long>> ledger = Arbitraries.longs().between(0, 300).set().ofMinSize(1).ofMaxSize(40);
        Arbitrary<Long> ult = Arbitraries.longs().between(0, 320);
        Arbitrary<Map<Nsu, List<Instant>>> vazios = Arbitraries.maps(
                Arbitraries.longs().between(0, 300).map(Nsu::new),
                Arbitraries.integers().between(0, 100)
                        .map(h -> AGORA.minus(Duration.ofHours(h))).list().ofMinSize(1).ofMaxSize(4)
                        .map(l -> l.stream().sorted().toList()))
                .ofMaxSize(15);
        return ledger.flatMap(l -> ult.flatMap(u -> vazios.map(v -> new Cenario(l, u, v))));
    }

    @Property
    void nuncaPedeNsuAcimaDoUltNsuNemJaNoLedger(@ForAll("cenarios") Cenario c,
                                                @ForAll @IntRange(max = 25) int usadosCnpj,
                                                @ForAll @IntRange(max = 25) int usadosGlobal) {
        var plano = PlanoRecuperacao.calcular(c.faixas(), new Nsu(c.ultNsu()), c.vazios(),
                usadosCnpj, usadosGlobal, AGORA, LIGADA);
        assertThat(plano.aConsultar()).allSatisfy(n -> {
            assertThat(n.valor()).isLessThanOrEqualTo(c.ultNsu());
            assertThat(c.ledger()).doesNotContain(n.valor());
        });
    }

    @Property
    void nuncaPassaDoOrcamento(@ForAll("cenarios") Cenario c,
                               @ForAll @IntRange(max = 25) int usadosCnpj,
                               @ForAll @IntRange(max = 25) int usadosGlobal) {
        var plano = PlanoRecuperacao.calcular(c.faixas(), new Nsu(c.ultNsu()), c.vazios(),
                usadosCnpj, usadosGlobal, AGORA, LIGADA);
        int orcamento = Math.max(0, Math.min(10 - usadosCnpj, 20 - usadosGlobal));
        assertThat(plano.aConsultar()).hasSizeLessThanOrEqualTo(orcamento);
    }

    @Property
    void ordemCrescente(@ForAll("cenarios") Cenario c) {
        var plano = PlanoRecuperacao.calcular(c.faixas(), new Nsu(c.ultNsu()), c.vazios(), 0, 0, AGORA, LIGADA);
        assertThat(plano.aConsultar()).isSorted().doesNotHaveDuplicates();
        assertThat(plano.esgotados()).isSorted().doesNotHaveDuplicates();
    }

    @Property
    void nsuComVazioHaMenosDe24hFicaDeFora(@ForAll("cenarios") Cenario c) {
        var plano = PlanoRecuperacao.calcular(c.faixas(), new Nsu(c.ultNsu()), c.vazios(), 0, 0, AGORA, LIGADA);
        assertThat(plano.aConsultar()).allSatisfy(n -> {
            List<Instant> vs = c.vazios().getOrDefault(n, List.of());
            vs.forEach(t -> assertThat(Duration.between(t, AGORA)).isGreaterThanOrEqualTo(Duration.ofHours(24)));
        });
    }

    @Property
    void nsuCom3VaziosFicaEsgotado(@ForAll("cenarios") Cenario c) {
        var plano = PlanoRecuperacao.calcular(c.faixas(), new Nsu(c.ultNsu()), c.vazios(), 0, 0, AGORA, LIGADA);
        Map<Nsu, Boolean> ehBuraco = new HashMap<>();
        c.faixas().forEach(f -> {
            for (long v = f.de().valor(); v <= f.ate().valor(); v++) ehBuraco.put(new Nsu(v), true);
        });
        List<Nsu> esperado = c.vazios().entrySet().stream()
                .filter(e -> e.getValue().size() >= 3 && ehBuraco.containsKey(e.getKey()))
                .map(Map.Entry::getKey).sorted().toList();
        assertThat(plano.esgotados()).containsExactlyElementsOf(esperado);
        assertThat(plano.aConsultar()).noneMatch(esperado::contains);
    }
}
