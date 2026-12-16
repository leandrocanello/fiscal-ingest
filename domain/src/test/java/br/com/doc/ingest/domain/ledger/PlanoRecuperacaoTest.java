package br.com.doc.ingest.domain.ledger;

import br.com.doc.ingest.domain.model.Nsu;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Plano de recuperação de buracos por consNSU (E3-S11, D2 e D4). */
class PlanoRecuperacaoTest {

    private static final Instant AGORA = Instant.parse("2026-12-16T12:00:00Z");
    private static final PoliticaRecuperacao LIGADA = PoliticaRecuperacao.PADRAO.comLigada(true);

    private static Nsu n(long v) {
        return new Nsu(v);
    }

    private static FaixaNsu f(long de, long ate) {
        return new FaixaNsu(n(de), n(ate));
    }

    @Test
    void padraoEhDesligadoComOsValoresDaDecisao() {
        PoliticaRecuperacao p = PoliticaRecuperacao.PADRAO;
        assertThat(p.ligada()).isFalse();
        assertThat(p.porCnpjPorHora()).isEqualTo(10);
        assertThat(p.globalPorHora()).isEqualTo(20);
        assertThat(p.intervaloEntreVazios()).isEqualTo(Duration.ofHours(24));
        assertThat(p.maxVazios()).isEqualTo(3);
    }

    @Test
    void desligadaNaoConsultaNada() {
        var plano = PlanoRecuperacao.calcular(List.of(f(2, 3)), n(10), Map.of(), 0, 0, AGORA,
                PoliticaRecuperacao.PADRAO);
        assertThat(plano.aConsultar()).isEmpty();
    }

    @Test
    void expandeFaixasEmOrdemCrescente() {
        var plano = PlanoRecuperacao.calcular(List.of(f(7, 8), f(2, 3)), n(10), Map.of(), 0, 0, AGORA, LIGADA);
        assertThat(plano.aConsultar()).containsExactly(n(2), n(3), n(7), n(8));
        assertThat(plano.esgotados()).isEmpty();
    }

    @Test
    void naoPassaDoUltNsu() {
        var plano = PlanoRecuperacao.calcular(List.of(f(5, 9)), n(6), Map.of(), 0, 0, AGORA, LIGADA);
        assertThat(plano.aConsultar()).containsExactly(n(5), n(6));
    }

    @Test
    void orcamentoEhOMenorEntreCnpjEGlobal() {
        var porCnpj = PlanoRecuperacao.calcular(List.of(f(1, 100)), n(100), Map.of(), 7, 0, AGORA, LIGADA);
        assertThat(porCnpj.aConsultar()).hasSize(3);
        var global = PlanoRecuperacao.calcular(List.of(f(1, 100)), n(100), Map.of(), 0, 18, AGORA, LIGADA);
        assertThat(global.aConsultar()).containsExactly(n(1), n(2));
    }

    @Test
    void orcamentoEstouradoNaoEhNegativo() {
        var plano = PlanoRecuperacao.calcular(List.of(f(1, 5)), n(5), Map.of(), 15, 30, AGORA, LIGADA);
        assertThat(plano.aConsultar()).isEmpty();
    }

    @Test
    void vazioHaMenosDe24hFicaDeForaEDepoisVolta() {
        Map<Nsu, List<Instant>> vazios = Map.of(n(2), List.of(AGORA.minus(Duration.ofHours(23))),
                n(3), List.of(AGORA.minus(Duration.ofHours(24))));
        var plano = PlanoRecuperacao.calcular(List.of(f(2, 3)), n(10), vazios, 0, 0, AGORA, LIGADA);
        assertThat(plano.aConsultar()).containsExactly(n(3));
        assertThat(plano.esgotados()).isEmpty();
    }

    @Test
    void tresVaziosFicaEsgotadoEForaDaConsulta() {
        Instant velho = AGORA.minus(Duration.ofDays(10));
        Map<Nsu, List<Instant>> vazios = Map.of(n(4), List.of(velho, velho.plusSeconds(1), velho.plusSeconds(2)));
        var plano = PlanoRecuperacao.calcular(List.of(f(3, 5)), n(10), vazios, 0, 0, AGORA, LIGADA);
        assertThat(plano.aConsultar()).containsExactly(n(3), n(5));
        assertThat(plano.esgotados()).containsExactly(n(4));
    }

    @Test
    void esgotadosAparecemMesmoDesligadaOuSemOrcamento() {
        Instant velho = AGORA.minus(Duration.ofDays(10));
        Map<Nsu, List<Instant>> vazios = Map.of(n(4), List.of(velho, velho, velho));
        var plano = PlanoRecuperacao.calcular(List.of(f(4, 4)), n(10), vazios, 99, 99, AGORA,
                PoliticaRecuperacao.PADRAO);
        assertThat(plano.esgotados()).containsExactly(n(4));
    }

    @Test
    void vazioDeNsuQueNaoEhMaisBuracoNaoViraEsgotado() {
        Instant velho = AGORA.minus(Duration.ofDays(10));
        Map<Nsu, List<Instant>> vazios = Map.of(n(9), List.of(velho, velho, velho));
        var plano = PlanoRecuperacao.calcular(List.of(f(2, 3)), n(10), vazios, 0, 0, AGORA, LIGADA);
        assertThat(plano.esgotados()).isEmpty();
    }

    @Test
    void faixaEnormeNaoEhExpandidaAlemDoOrcamento() {
        var plano = PlanoRecuperacao.calcular(List.of(f(1, Long.MAX_VALUE - 1)), n(Long.MAX_VALUE - 1),
                Map.of(), 0, 0, AGORA, LIGADA);
        assertThat(plano.aConsultar()).hasSize(10);
    }
}
