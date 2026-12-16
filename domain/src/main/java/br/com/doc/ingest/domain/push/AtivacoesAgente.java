package br.com.doc.ingest.domain.push;

import java.time.Instant;

/**
 * Porta do ciclo de vida do agente (DA-113, DA-114). A ativação entra no passo seguinte da E5-S09
 * (DA-119). Cada transição grava um evento append-only em {@code agente_evento}.
 */
public interface AtivacoesAgente {

    /**
     * Cria o agente {@code PENDENTE}, os vínculos em {@code agente_empresa} e o evento {@code CODIGO_EMITIDO}
     * numa única transação do tenant.
     *
     * @return id do agente criado
     */
    long emitir(AgentePendente pendente);

    /**
     * Revoga o agente ({@code PENDENTE} ou {@code ATIVO}) do tenant e grava o evento {@code REVOGADO}.
     *
     * @return {@code false} se o agente não existe no tenant ou já estava revogado
     */
    boolean revogar(long tenantId, long agenteId, AtorAgente ator, Instant agora);
}
