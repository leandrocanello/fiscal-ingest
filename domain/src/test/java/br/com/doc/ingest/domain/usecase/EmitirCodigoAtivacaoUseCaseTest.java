package br.com.doc.ingest.domain.usecase;

import br.com.doc.ingest.domain.push.AgentePendente;
import br.com.doc.ingest.domain.push.AtivacoesAgente;
import br.com.doc.ingest.domain.push.AtorAgente;
import br.com.doc.ingest.domain.push.CodigoAtivacao;
import br.com.doc.ingest.domain.push.CodigoEmitido;
import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EmitirCodigoAtivacaoUseCaseTest {

    private static final Instant AGORA = Instant.parse("2026-12-16T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(AGORA, ZoneOffset.UTC);

    private final AtivacoesFake porta = new AtivacoesFake();
    private final EmitirCodigoAtivacaoUseCase useCase =
            new EmitirCodigoAtivacaoUseCase(porta, new SecureRandom(), CLOCK);

    @Test
    void emiteCodigoComValidadePadraoDe24hEChamaAPorta() {
        CodigoEmitido emitido = useCase.emitir(7L, "Servidor ERP", Set.of(10L, 11L), AtorAgente.OPERADOR);

        assertThat(emitido.agenteId()).isEqualTo(99L);
        assertThat(emitido.expiraEm()).isEqualTo(AGORA.plus(Duration.ofHours(24)));
        assertThat(porta.emitidos).singleElement().satisfies(p -> {
            assertThat(p.tenantId()).isEqualTo(7L);
            assertThat(p.nome()).isEqualTo("Servidor ERP");
            assertThat(p.empresaIds()).containsExactlyInAnyOrder(10L, 11L);
            assertThat(p.codigoHash()).isEqualTo(emitido.codigo().hash());
            assertThat(p.expiraEm()).isEqualTo(emitido.expiraEm());
            assertThat(p.ator()).isEqualTo(AtorAgente.OPERADOR);
        });
    }

    @Test
    void codigoDevolvidoNormalizaParaOMesmoHashGravado() {
        CodigoEmitido emitido = useCase.emitir(7L, "pc", Set.of(10L), AtorAgente.SISTEMA);

        char[] mostrado = emitido.codigo().codigo();
        assertThat(CodigoAtivacao.normalizar(mostrado)).get()
                .extracting(CodigoAtivacao::hash).isEqualTo(porta.emitidos.get(0).codigoHash());
        Arrays.fill(mostrado, '\0');
    }

    @Test
    void validadeConfiguravel() {
        var curto = new EmitirCodigoAtivacaoUseCase(porta, new SecureRandom(), CLOCK, Duration.ofMinutes(30));

        assertThat(curto.emitir(7L, "pc", Set.of(10L), AtorAgente.OPERADOR).expiraEm())
                .isEqualTo(AGORA.plus(Duration.ofMinutes(30)));
    }

    @Test
    void validadeZeroOuNegativaERecusada() {
        assertThatThrownBy(() -> new EmitirCodigoAtivacaoUseCase(porta, new SecureRandom(), CLOCK, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EmitirCodigoAtivacaoUseCase(porta, new SecureRandom(), CLOCK,
                Duration.ofHours(-1))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void listaDeEmpresasVaziaERecusadaSemChamarAPorta() {
        assertThatThrownBy(() -> useCase.emitir(7L, "pc", Set.of(), AtorAgente.OPERADOR))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(porta.emitidos).isEmpty();
    }

    @Test
    void nomeEmBrancoOuLongoDemaisERecusadoSemChamarAPorta() {
        assertThatThrownBy(() -> useCase.emitir(7L, "  ", Set.of(10L), AtorAgente.OPERADOR))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> useCase.emitir(7L, null, Set.of(10L), AtorAgente.OPERADOR))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> useCase.emitir(7L, "x".repeat(101), Set.of(10L), AtorAgente.OPERADOR))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(porta.emitidos).isEmpty();
    }

    @Test
    void nomeCom100CaracteresEAceito() {
        useCase.emitir(7L, "x".repeat(100), Set.of(10L), AtorAgente.OPERADOR);

        assertThat(porta.emitidos).hasSize(1);
    }

    @Test
    void doisCodigosEmitidosSaoDiferentes() {
        String h1 = useCase.emitir(7L, "a", Set.of(10L), AtorAgente.OPERADOR).codigo().hash();
        String h2 = useCase.emitir(7L, "b", Set.of(10L), AtorAgente.OPERADOR).codigo().hash();

        assertThat(h1).isNotEqualTo(h2);
    }

    @Test
    void agentePendenteNaoExpoeOHashNoToString() {
        useCase.emitir(7L, "pc", Set.of(10L), AtorAgente.OPERADOR);

        AgentePendente p = porta.emitidos.get(0);
        assertThat(p.toString()).doesNotContain(p.codigoHash());
    }

    static final class AtivacoesFake implements AtivacoesAgente {
        final List<AgentePendente> emitidos = new ArrayList<>();

        @Override
        public long emitir(AgentePendente pendente) {
            emitidos.add(pendente);
            return 99L;
        }

        @Override
        public java.util.Optional<br.com.doc.ingest.domain.push.AtivacaoRegistrada> ativar(String codigoHash,
                String credencialHash, br.com.doc.ingest.domain.push.DadosAgente dados, Instant agora) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean revogar(long tenantId, long agenteId, AtorAgente ator, Instant agora) {
            throw new UnsupportedOperationException();
        }
    }
}
