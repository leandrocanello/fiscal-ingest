package br.com.doc.ingest.domain.push;

import java.time.Instant;
import java.util.Optional;

/**
 * Porta do ciclo de vida do agente (DA-113, DA-114, DA-119). Cada transição grava um evento append-only em
 * {@code agente_evento}.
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
     * Troca o código (pelo hash) pela credencial (pelo hash), se o agente estiver {@code PENDENTE} e o código
     * não tiver expirado em {@code agora}: o agente vira {@code ATIVO}, o hash do código é apagado (uso único)
     * e o evento {@code ATIVADO} é gravado.
     *
     * @return vazio se o código é desconhecido, expirado, já usado ou de agente revogado
     */
    Optional<AtivacaoRegistrada> ativar(String codigoHash, String credencialHash, DadosAgente dados, Instant agora);

    /**
     * Revoga o agente ({@code PENDENTE} ou {@code ATIVO}) do tenant e grava o evento {@code REVOGADO}.
     *
     * @return {@code false} se o agente não existe no tenant ou já estava revogado
     */
    boolean revogar(long tenantId, long agenteId, AtorAgente ator, Instant agora);
}
