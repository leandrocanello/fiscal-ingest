package br.com.doc.ingest.domain.coleta;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Set;

import static br.com.doc.ingest.domain.coleta.EstadoColeta.*;
import static org.assertj.core.api.Assertions.assertThat;

/** Matriz de transições do estado_coleta (CLAUDE.md §6.6, DA-51, DA-52). */
@DisplayName("MaquinaEstadosColeta (matriz de transições)")
class MaquinaEstadosColetaTest {

    private static final Set<EstadoColeta> ESTADOS_DE_FATO =
            EnumSet.of(ATIVO, AGUARDANDO_CERTIFICADO, CERT_VENCIDO, PAUSADO_PELO_CLIENTE, CONSENTIMENTO_REVOGADO);

    @Test
    @DisplayName("transições permitidas segundo a matriz, para todos os pares")
    void transicoesPermitidasSegundoAMatriz() {
        for (EstadoColeta de : EstadoColeta.values()) {
            for (EstadoColeta para : EstadoColeta.values()) {
                for (Ator ator : Ator.values()) {
                    boolean esperado;
                    if (de == para) {
                        esperado = true;
                    } else if (para == BLOQUEADO_ATE) {
                        esperado = false;
                    } else if (de == ERRO_DEFINITIVO) {
                        esperado = ator == Ator.OPERADOR;
                    } else {
                        esperado = true;
                    }
                    assertThat(MaquinaEstadosColeta.permitida(de, para, ator))
                            .as("%s -> %s por %s", de, para, ator)
                            .isEqualTo(esperado);
                }
            }
        }
    }

    @Test
    @DisplayName("nunca se transita para BLOQUEADO_ATE: é derivado (DA-51)")
    void paraBloqueadoAteEhSempreRecusada() {
        for (EstadoColeta de : EstadoColeta.values()) {
            if (de == BLOQUEADO_ATE) continue;
            for (Ator ator : Ator.values()) {
                assertThat(MaquinaEstadosColeta.permitida(de, BLOQUEADO_ATE, ator)).isFalse();
            }
        }
    }

    @Test
    @DisplayName("mesmo estado é no-op e decidir não propõe mudança")
    void mesmoEstadoEhNoOp() {
        for (EstadoColeta e : EstadoColeta.values()) {
            assertThat(MaquinaEstadosColeta.ehNoOp(e, e)).isTrue();
        }
        assertThat(MaquinaEstadosColeta.ehNoOp(ATIVO, CERT_VENCIDO)).isFalse();
    }

    @Test
    @DisplayName("ERRO_DEFINITIVO só sai por operador; qualquer estado vai para ele")
    void erroDefinitivoSoSaiPorOperadorComMotivo() {
        for (EstadoColeta para : ESTADOS_DE_FATO) {
            assertThat(MaquinaEstadosColeta.permitida(ERRO_DEFINITIVO, para, Ator.SISTEMA)).isFalse();
            assertThat(MaquinaEstadosColeta.permitida(ERRO_DEFINITIVO, para, Ator.OPERADOR)).isTrue();
            assertThat(MaquinaEstadosColeta.permitida(para, ERRO_DEFINITIVO, Ator.SISTEMA)).isTrue();
        }
    }
}
