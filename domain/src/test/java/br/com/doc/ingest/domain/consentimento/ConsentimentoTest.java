package br.com.doc.ingest.domain.consentimento;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConsentimentoTest {

    static final Instant T0 = Instant.parse("2026-11-01T12:00:00Z");

    static Consentimento concessao(Instant concedidoEm, Instant validoAte) {
        return new Consentimento(1L, 10L, 20L, Finalidade.COLETA_DFE, "contrato", "operador",
                concedidoEm, validoAte, "contrato/2026-001");
    }

    @Test
    void vigenteQuandoConcedidoEmIgualAgora() {
        assertThat(concessao(T0, null).vigenteEm(T0, Optional.empty())).isTrue();
    }

    @Test
    void naoVigenteAntesDaConcessao() {
        assertThat(concessao(T0, null).vigenteEm(T0.minusSeconds(1), Optional.empty())).isFalse();
    }

    @Test
    void naoVigenteQuandoValidoAteIgualAgora() {
        var c = concessao(T0, T0.plusSeconds(60));
        assertThat(c.vigenteEm(T0.plusSeconds(59), Optional.empty())).isTrue();
        assertThat(c.vigenteEm(T0.plusSeconds(60), Optional.empty())).isFalse();
    }

    @Test
    void semValidoAteValeParaSempre() {
        assertThat(concessao(T0, null).vigenteEm(T0.plusSeconds(10L * 365 * 86400), Optional.empty())).isTrue();
    }

    @Test
    void revogadoNaoEhVigente() {
        var c = concessao(T0, null);
        var rev = Optional.of(new Revogacao(1L, "operador", T0.plusSeconds(100)));
        assertThat(c.vigenteEm(T0.plusSeconds(99), rev)).isTrue();
        // limite: revogado_em == agora já revogou
        assertThat(c.vigenteEm(T0.plusSeconds(100), rev)).isFalse();
        assertThat(c.vigenteEm(T0.plusSeconds(101), rev)).isFalse();
    }

    @Test
    void revogacaoAntesDaConcessaoEhRecusada() {
        var c = concessao(T0, null);
        var rev = Optional.of(new Revogacao(1L, "operador", T0.minusSeconds(1)));
        assertThatThrownBy(() -> c.vigenteEm(T0, rev)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void revogacaoDeOutraConcessaoEhRecusada() {
        var c = concessao(T0, null);
        var rev = Optional.of(new Revogacao(2L, "operador", T0.plusSeconds(1)));
        assertThatThrownBy(() -> c.vigenteEm(T0, rev)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void outraFinalidadeNaoConta() {
        var c = concessao(T0, null);
        assertThat(c.vigenteEm(T0, Finalidade.CIENCIA_AUTOMATICA, Optional.empty())).isFalse();
        assertThat(c.vigenteEm(T0, Finalidade.COLETA_DFE, Optional.empty())).isTrue();
    }

    @Test
    void rejeitaNulosEEvidenciaVazia() {
        assertThatThrownBy(() -> new Consentimento(1L, 10L, 20L, null, "e", "o", T0, null, "ev"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Consentimento(1L, 10L, 20L, Finalidade.COLETA_DFE, null, "o", T0, null, "ev"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Consentimento(1L, 10L, 20L, Finalidade.COLETA_DFE, "e", null, T0, null, "ev"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Consentimento(1L, 10L, 20L, Finalidade.COLETA_DFE, "e", "o", null, null, "ev"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Consentimento(1L, 10L, 20L, Finalidade.COLETA_DFE, "e", "o", T0, null, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Consentimento(1L, 10L, 20L, Finalidade.COLETA_DFE, "e", "o", T0, null, "  "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Revogacao(1L, null, T0)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Revogacao(1L, "o", null)).isInstanceOf(NullPointerException.class);
    }
}
