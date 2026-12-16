package br.com.doc.ingest.domain.usecase;

import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.push.AgenteAtivado;
import br.com.doc.ingest.domain.push.AgentePendente;
import br.com.doc.ingest.domain.push.AtivacaoRegistrada;
import br.com.doc.ingest.domain.push.AtivacoesAgente;
import br.com.doc.ingest.domain.push.AtorAgente;
import br.com.doc.ingest.domain.push.CodigoAtivacao;
import br.com.doc.ingest.domain.push.CredencialAgente;
import br.com.doc.ingest.domain.push.DadosAgente;
import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AtivarAgenteUseCaseTest {

    private static final Instant AGORA = Instant.parse("2026-12-16T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(AGORA, ZoneOffset.UTC);
    private static final Cnpj EMPRESA = new Cnpj("12345678000195");
    private static final DadosAgente DADOS = new DadosAgente("Servidor ERP", "windows", "0.1.0");

    private final AtivacoesFake porta = new AtivacoesFake();
    private final List<CredencialAgente> geradas = new ArrayList<>();
    private final Supplier<CredencialAgente> gerador = () -> {
        CredencialAgente c = CredencialAgente.gerar(new SecureRandom());
        geradas.add(c);
        return c;
    };
    private final AtivarAgenteUseCase useCase = new AtivarAgenteUseCase(porta, gerador, CLOCK);

    private static char[] codigoValido() {
        return CodigoAtivacao.gerar(new SecureRandom()).codigo();
    }

    @Test
    void formatoInvalidoDaVazioSemChamarAPorta() {
        assertThat(useCase.ativar("curto".toCharArray(), DADOS)).isEmpty();
        assertThat(useCase.ativar("IIII-IIII-IIII-IIII".toCharArray(), DADOS)).isEmpty();
        assertThat(useCase.ativar(null, DADOS)).isEmpty();

        assertThat(porta.chamadas).isEmpty();
        assertThat(geradas).isEmpty();
    }

    @Test
    void codigoValidoChamaAPortaComHashesDadosEAgora() {
        char[] codigo = codigoValido();
        String hashEsperado = CodigoAtivacao.normalizar(codigo).orElseThrow().hash();
        porta.resposta = Optional.of(new AtivacaoRegistrada(7L, 42L, List.of(EMPRESA)));

        useCase.ativar(codigo, DADOS);

        assertThat(porta.chamadas).singleElement().satisfies(c -> {
            assertThat(c.codigoHash()).isEqualTo(hashEsperado);
            assertThat(c.credencialHash()).isEqualTo(geradas.get(0).hash());
            assertThat(c.dados()).isEqualTo(DADOS);
            assertThat(c.agora()).isEqualTo(AGORA);
        });
    }

    @Test
    void portaVaziaDaVazioEZeraOTokenGerado() {
        porta.resposta = Optional.empty();

        assertThat(useCase.ativar(codigoValido(), DADOS)).isEmpty();

        assertThat(geradas).singleElement().satisfies(c -> assertThat(c.token()).containsOnly('\0'));
    }

    @Test
    void sucessoDevolveTenantAgenteEmpresasECredencial() {
        porta.resposta = Optional.of(new AtivacaoRegistrada(7L, 42L, List.of(EMPRESA)));

        AgenteAtivado ativado = useCase.ativar(codigoValido(), DADOS).orElseThrow();

        assertThat(ativado.tenantId()).isEqualTo(7L);
        assertThat(ativado.agenteId()).isEqualTo(42L);
        assertThat(ativado.empresas()).containsExactly(EMPRESA);
        assertThat(ativado.credencial()).isSameAs(geradas.get(0));
        assertThat(CredencialAgente.hashDe(ativado.credencial().token())).isEqualTo(porta.chamadas.get(0).credencialHash());
    }

    @Test
    void agenteAtivadoNaoExpoeOTokenNoToString() {
        porta.resposta = Optional.of(new AtivacaoRegistrada(7L, 42L, List.of(EMPRESA)));

        AgenteAtivado ativado = useCase.ativar(codigoValido(), DADOS).orElseThrow();

        String token = new String(ativado.credencial().token());
        assertThat(ativado.toString()).doesNotContain(token).doesNotContain(ativado.credencial().hash());
    }

    @Test
    void charArrayRecebidoEZeradoAoFinal() {
        char[] valido = codigoValido();
        porta.resposta = Optional.of(new AtivacaoRegistrada(7L, 42L, List.of(EMPRESA)));
        useCase.ativar(valido, DADOS);
        assertThat(valido).containsOnly('\0');

        char[] recusadoPelaPorta = codigoValido();
        porta.resposta = Optional.empty();
        useCase.ativar(recusadoPelaPorta, DADOS);
        assertThat(recusadoPelaPorta).containsOnly('\0');

        char[] invalido = "abc".toCharArray();
        useCase.ativar(invalido, DADOS);
        assertThat(invalido).containsOnly('\0');
    }

    @Test
    void charArrayEZeradoMesmoSeAPortaLancar() {
        char[] codigo = codigoValido();
        porta.falha = new IllegalStateException("banco fora");

        assertThatThrownBy(() -> useCase.ativar(codigo, DADOS)).isSameAs(porta.falha);

        assertThat(codigo).containsOnly('\0');
        assertThat(geradas).singleElement().satisfies(c -> assertThat(c.token()).containsOnly('\0'));
    }

    @Test
    void dadosAgenteLimitaTamanhos() {
        new DadosAgente("x".repeat(100), "s".repeat(64), "v".repeat(64));

        assertThatThrownBy(() -> new DadosAgente("x".repeat(101), "windows", "1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DadosAgente("pc", "s".repeat(65), "1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DadosAgente("pc", "windows", "v".repeat(65)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DadosAgente(" ", "windows", "1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DadosAgente("pc", null, "1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DadosAgente("pc", "windows", ""))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void credencialZeradaNaoRevelaMaisOToken() {
        CredencialAgente c = CredencialAgente.gerar(new SecureRandom());
        String hash = c.hash();

        c.zerar();

        assertThat(c.token()).containsOnly('\0');
        assertThat(c.hash()).isEqualTo(hash);
    }

    record Chamada(String codigoHash, String credencialHash, DadosAgente dados, Instant agora) {
    }

    static final class AtivacoesFake implements AtivacoesAgente {
        final List<Chamada> chamadas = new ArrayList<>();
        Optional<AtivacaoRegistrada> resposta = Optional.empty();
        RuntimeException falha;

        @Override
        public long emitir(AgentePendente pendente) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<AtivacaoRegistrada> ativar(String codigoHash, String credencialHash, DadosAgente dados,
                                                   Instant agora) {
            chamadas.add(new Chamada(codigoHash, credencialHash, dados, agora));
            if (falha != null) {
                throw falha;
            }
            return resposta;
        }

        @Override
        public boolean revogar(long tenantId, long agenteId, AtorAgente ator, Instant agora) {
            throw new UnsupportedOperationException();
        }
    }
}
