package br.com.doc.ingest.domain.coleta;

import java.util.Objects;

/**
 * Regra pura da máquina de estados do {@code estado_coleta} (CLAUDE.md §6.6, DA-51, DA-52).
 * Não toca cursor, versão, lease nem bloqueio: só decide o {@link EstadoColeta}.
 */
public final class MaquinaEstadosColeta {

    private MaquinaEstadosColeta() {
    }

    /** Transição para o mesmo estado não muda nada e não gera auditoria. */
    public static boolean ehNoOp(EstadoColeta de, EstadoColeta para) {
        return Objects.requireNonNull(de) == Objects.requireNonNull(para);
    }

    /**
     * A matriz: para {@code BLOQUEADO_ATE} nunca (derivado); de {@code ERRO_DEFINITIVO} só o operador;
     * qualquer estado vai para {@code ERRO_DEFINITIVO}; os demais transitam entre si. Mesmo estado é no-op permitido.
     */
    public static boolean permitida(EstadoColeta de, EstadoColeta para, Ator ator) {
        Objects.requireNonNull(ator, "ator");
        if (ehNoOp(de, para)) {
            return true;
        }
        if (para == EstadoColeta.BLOQUEADO_ATE) {
            return false;
        }
        if (de == EstadoColeta.ERRO_DEFINITIVO) {
            return ator == Ator.OPERADOR;
        }
        return true;
    }

    /** Estado que os fatos pedem. Prioridade: consentimento > pausa > sem certificado > vencido > ativo. */
    public static EstadoColeta decidir(EstadoColeta atual, FatosColeta fatos) {
        Objects.requireNonNull(atual, "atual");
        Objects.requireNonNull(fatos, "fatos");
        if (atual == EstadoColeta.ERRO_DEFINITIVO) {
            return EstadoColeta.ERRO_DEFINITIVO;
        }
        if (!fatos.consentida()) {
            return EstadoColeta.CONSENTIMENTO_REVOGADO;
        }
        if (fatos.pausado()) {
            return EstadoColeta.PAUSADO_PELO_CLIENTE;
        }
        return switch (fatos.certificado()) {
            case AUSENTE -> EstadoColeta.AGUARDANDO_CERTIFICADO;
            case VENCIDO -> EstadoColeta.CERT_VENCIDO;
            case VALIDO -> EstadoColeta.ATIVO;
        };
    }
}
