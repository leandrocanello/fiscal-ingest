package br.com.doc.ingest.domain.coleta;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static br.com.doc.ingest.domain.coleta.EstadoColeta.*;
import static br.com.doc.ingest.domain.coleta.SituacaoCertificado.*;
import static org.assertj.core.api.Assertions.assertThat;

/** Prioridade: ERRO_DEFINITIVO > CONSENTIMENTO_REVOGADO > PAUSADO > AGUARDANDO_CERTIFICADO > CERT_VENCIDO > ATIVO (DA-52). */
@DisplayName("MaquinaEstadosColeta.decidir (prioridade dos fatos)")
class ReavaliacaoColetaTest {

    private static EstadoColeta decidir(EstadoColeta atual, boolean consentida, SituacaoCertificado cert, boolean pausado) {
        return MaquinaEstadosColeta.decidir(atual, new FatosColeta(consentida, cert, pausado));
    }

    @Test
    @DisplayName("ERRO_DEFINITIVO permanece, qualquer que seja o fato")
    void erroDefinitivoPermanece() {
        assertThat(decidir(ERRO_DEFINITIVO, true, VALIDO, false)).isEqualTo(ERRO_DEFINITIVO);
        assertThat(decidir(ERRO_DEFINITIVO, false, AUSENTE, true)).isEqualTo(ERRO_DEFINITIVO);
    }

    @Test
    @DisplayName("sem consentimento vence pausa, certificado ausente e vencido")
    void semConsentimentoNuncaAtivo() {
        for (SituacaoCertificado c : SituacaoCertificado.values()) {
            for (boolean pausado : new boolean[]{true, false}) {
                assertThat(decidir(ATIVO, false, c, pausado)).isEqualTo(CONSENTIMENTO_REVOGADO);
            }
        }
    }

    @Test
    @DisplayName("pausa vence certificado ausente e vencido")
    void pausaVenceCertificado() {
        assertThat(decidir(ATIVO, true, AUSENTE, true)).isEqualTo(PAUSADO_PELO_CLIENTE);
        assertThat(decidir(ATIVO, true, VENCIDO, true)).isEqualTo(PAUSADO_PELO_CLIENTE);
        assertThat(decidir(ATIVO, true, VALIDO, true)).isEqualTo(PAUSADO_PELO_CLIENTE);
    }

    @Test
    @DisplayName("sem certificado vira AGUARDANDO_CERTIFICADO")
    void semCertificadoViraAguardandoCertificado() {
        assertThat(decidir(ATIVO, true, AUSENTE, false)).isEqualTo(AGUARDANDO_CERTIFICADO);
    }

    @Test
    @DisplayName("certificado vencido vira CERT_VENCIDO")
    void vencidoViraCertVencido() {
        assertThat(decidir(ATIVO, true, VENCIDO, false)).isEqualTo(CERT_VENCIDO);
    }

    @Test
    @DisplayName("tudo em ordem volta a ATIVO, de qualquer estado de fato")
    void tudoEmOrdemVoltaAAtivo() {
        for (EstadoColeta atual : new EstadoColeta[]{
                AGUARDANDO_CERTIFICADO, CERT_VENCIDO, PAUSADO_PELO_CLIENTE, CONSENTIMENTO_REVOGADO, ATIVO}) {
            assertThat(decidir(atual, true, VALIDO, false)).isEqualTo(ATIVO);
        }
    }
}
