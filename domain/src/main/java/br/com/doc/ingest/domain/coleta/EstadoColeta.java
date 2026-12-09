package br.com.doc.ingest.domain.coleta;

/**
 * Estados do {@code estado_coleta} (CLAUDE.md §6.6; mesmos valores do {@code check} da V1).
 * {@link #BLOQUEADO_ATE} é derivado ({@code ATIVO} e agora &lt; bloqueado_ate) e nunca é gravado (DA-51).
 */
public enum EstadoColeta {
    ATIVO,
    BLOQUEADO_ATE,
    AGUARDANDO_CERTIFICADO,
    CERT_VENCIDO,
    PAUSADO_PELO_CLIENTE,
    CONSENTIMENTO_REVOGADO,
    ERRO_DEFINITIVO
}
