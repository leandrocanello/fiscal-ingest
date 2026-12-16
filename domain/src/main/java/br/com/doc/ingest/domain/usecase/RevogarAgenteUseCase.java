package br.com.doc.ingest.domain.usecase;

import br.com.doc.ingest.domain.push.AtivacoesAgente;
import br.com.doc.ingest.domain.push.AtorAgente;

import java.time.Clock;
import java.util.Objects;

/**
 * Revoga um agente do tenant (§10.4; DA-114). O efeito é imediato: o próximo request do agente já é
 * recusado e um código ainda pendente deixa de ativar.
 */
public final class RevogarAgenteUseCase {

    private final AtivacoesAgente ativacoes;
    private final Clock clock;

    public RevogarAgenteUseCase(AtivacoesAgente ativacoes, Clock clock) {
        this.ativacoes = Objects.requireNonNull(ativacoes, "ativacoes");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** @return {@code false} se o agente não existe no tenant ou já estava revogado */
    public boolean revogar(long tenantId, long agenteId, AtorAgente ator) {
        Objects.requireNonNull(ator, "ator");
        return ativacoes.revogar(tenantId, agenteId, ator, clock.instant());
    }
}
