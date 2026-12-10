package br.com.doc.ingest.domain.consentimento;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class ConsentimentoPropriedadesTest {

    private static final Instant BASE = Instant.parse("2026-01-01T00:00:00Z");

    @Provide
    Arbitrary<Long> segundos() {
        return Arbitraries.longs().between(0, 1_000_000);
    }

    @Property
    void revogadoNuncaVoltaAVigente(@ForAll("segundos") long concessao,
                                    @ForAll("segundos") long atraso,
                                    @ForAll("segundos") long depois,
                                    @ForAll("segundos") long validade) {
        var c = new Consentimento(1L, 1L, 1L, Finalidade.COLETA_DFE, "e", "o",
                BASE.plusSeconds(concessao), validade % 2 == 0 ? null : BASE.plusSeconds(concessao + validade), "ev");
        var rev = Optional.of(new Revogacao(1L, "o", BASE.plusSeconds(concessao + atraso)));
        assertThat(c.vigenteEm(BASE.plusSeconds(concessao + atraso + depois), rev)).isFalse();
    }

    @Property
    void vigenciaEhMonotonaDepoisDoValidoAte(@ForAll("segundos") long concessao,
                                             @ForAll("segundos") long validade,
                                             @ForAll("segundos") long extra) {
        var validoAte = BASE.plusSeconds(concessao + validade);
        var c = new Consentimento(1L, 1L, 1L, Finalidade.COLETA_DFE, "e", "o",
                BASE.plusSeconds(concessao), validoAte, "ev");
        assertThat(c.vigenteEm(validoAte.plusSeconds(extra), Optional.empty())).isFalse();
    }
}
