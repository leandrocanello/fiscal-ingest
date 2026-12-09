package br.com.doc.ingest.domain.coleta;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

import static org.assertj.core.api.Assertions.assertThat;

class MaquinaEstadosColetaPropriedadesTest {

    @Provide
    Arbitrary<FatosColeta> fatos() {
        return Combinators.combine(
                Arbitraries.of(true, false),
                Arbitraries.of(SituacaoCertificado.class),
                Arbitraries.of(true, false)).as(FatosColeta::new);
    }

    @Provide
    Arbitrary<EstadoColeta> estadosGravaveis() {
        return Arbitraries.of(EstadoColeta.class).filter(e -> e != EstadoColeta.BLOQUEADO_ATE);
    }

    @Property
    void resultadoSempreAlcancavelPelaMatriz(@ForAll("estadosGravaveis") EstadoColeta atual, @ForAll("fatos") FatosColeta f) {
        EstadoColeta novo = MaquinaEstadosColeta.decidir(atual, f);
        assertThat(MaquinaEstadosColeta.permitida(atual, novo, Ator.SISTEMA)).isTrue();
        assertThat(novo).isNotEqualTo(EstadoColeta.BLOQUEADO_ATE);
    }

    @Property
    void semConsentimentoNuncaAtivo(@ForAll("estadosGravaveis") EstadoColeta atual,
                                    @ForAll SituacaoCertificado cert, @ForAll boolean pausado) {
        EstadoColeta novo = MaquinaEstadosColeta.decidir(atual, new FatosColeta(false, cert, pausado));
        assertThat(novo).isNotEqualTo(EstadoColeta.ATIVO);
    }

    @Property
    void erroDefinitivoNuncaSaiSemOperador(@ForAll("fatos") FatosColeta f) {
        assertThat(MaquinaEstadosColeta.decidir(EstadoColeta.ERRO_DEFINITIVO, f))
                .isEqualTo(EstadoColeta.ERRO_DEFINITIVO);
        for (EstadoColeta para : EstadoColeta.values()) {
            if (para != EstadoColeta.ERRO_DEFINITIVO) {
                assertThat(MaquinaEstadosColeta.permitida(EstadoColeta.ERRO_DEFINITIVO, para, Ator.SISTEMA)).isFalse();
            }
        }
    }
}
