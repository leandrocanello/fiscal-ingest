package br.com.doc.ingest.domain.usecase;

import br.com.doc.ingest.domain.push.AgentePendente;
import br.com.doc.ingest.domain.push.AtivacoesAgente;
import br.com.doc.ingest.domain.push.AtorAgente;
import br.com.doc.ingest.domain.push.CodigoAtivacao;
import br.com.doc.ingest.domain.push.CodigoEmitido;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;

/**
 * Emite o código de uso único com que um agente novo se ativa (§10.4; DA-113, DA-114). O agente nasce
 * {@code PENDENTE} e já vinculado às empresas que poderá enviar. Só o hash do código é persistido.
 */
public final class EmitirCodigoAtivacaoUseCase {

    public static final Duration VALIDADE_PADRAO = Duration.ofHours(24);

    private final AtivacoesAgente ativacoes;
    private final SecureRandom aleatorio;
    private final Clock clock;
    private final Duration validade;

    public EmitirCodigoAtivacaoUseCase(AtivacoesAgente ativacoes, SecureRandom aleatorio, Clock clock) {
        this(ativacoes, aleatorio, clock, VALIDADE_PADRAO);
    }

    public EmitirCodigoAtivacaoUseCase(AtivacoesAgente ativacoes, SecureRandom aleatorio, Clock clock,
                                       Duration validade) {
        this.ativacoes = Objects.requireNonNull(ativacoes, "ativacoes");
        this.aleatorio = Objects.requireNonNull(aleatorio, "aleatorio");
        this.clock = Objects.requireNonNull(clock, "clock");
        Objects.requireNonNull(validade, "validade");
        if (validade.isZero() || validade.isNegative()) {
            throw new IllegalArgumentException("validade do código deve ser positiva");
        }
        this.validade = validade;
    }

    /** @throws IllegalArgumentException se o nome ou a lista de empresas forem inválidos (nada é gravado) */
    public CodigoEmitido emitir(long tenantId, String nome, Set<Long> empresaIds, AtorAgente ator) {
        CodigoAtivacao codigo = CodigoAtivacao.gerar(aleatorio);
        Instant expiraEm = clock.instant().plus(validade);
        AgentePendente pendente = new AgentePendente(tenantId, nome, empresaIds, codigo.hash(), expiraEm, ator);
        long agenteId = ativacoes.emitir(pendente);
        return new CodigoEmitido(agenteId, codigo, expiraEm);
    }
}
