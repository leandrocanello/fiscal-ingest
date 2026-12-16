package br.com.doc.ingest.domain.usecase;

import br.com.doc.ingest.domain.push.AgentePendente;
import br.com.doc.ingest.domain.push.AtivacoesAgente;
import br.com.doc.ingest.domain.push.AtorAgente;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class RevogarAgenteUseCaseTest {

    private static final Instant AGORA = Instant.parse("2026-12-16T12:00:00Z");

    private final AtivacoesFake porta = new AtivacoesFake();
    private final RevogarAgenteUseCase useCase =
            new RevogarAgenteUseCase(porta, Clock.fixed(AGORA, ZoneOffset.UTC));

    @Test
    void repassaOInstanteDoClockEOAtor() {
        assertThat(useCase.revogar(7L, 42L, AtorAgente.OPERADOR)).isTrue();

        assertThat(porta.chamadas).containsExactly("7/42/OPERADOR/" + AGORA);
    }

    @Test
    void revogarDuasVezesASegundaDevolveFalse() {
        assertThat(useCase.revogar(7L, 42L, AtorAgente.OPERADOR)).isTrue();
        assertThat(useCase.revogar(7L, 42L, AtorAgente.OPERADOR)).isFalse();
    }

    @Test
    void agenteDesconhecidoDevolveFalse() {
        porta.existentes.clear();

        assertThat(useCase.revogar(7L, 42L, AtorAgente.SISTEMA)).isFalse();
    }

    static final class AtivacoesFake implements AtivacoesAgente {
        final List<String> chamadas = new ArrayList<>();
        final Set<Long> existentes = new HashSet<>(Set.of(42L));

        @Override
        public long emitir(AgentePendente pendente) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.util.Optional<br.com.doc.ingest.domain.push.AtivacaoRegistrada> ativar(String codigoHash,
                String credencialHash, br.com.doc.ingest.domain.push.DadosAgente dados, Instant agora) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean revogar(long tenantId, long agenteId, AtorAgente ator, Instant agora) {
            chamadas.add(tenantId + "/" + agenteId + "/" + ator + "/" + agora);
            return existentes.remove(agenteId);
        }
    }
}
