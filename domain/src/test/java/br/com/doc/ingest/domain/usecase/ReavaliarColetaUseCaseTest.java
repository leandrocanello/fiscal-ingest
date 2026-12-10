package br.com.doc.ingest.domain.usecase;

import br.com.doc.ingest.domain.coleta.Ator;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.coleta.ConfirmacaoLote;
import br.com.doc.ingest.domain.coleta.EstadoColeta;
import br.com.doc.ingest.domain.coleta.EstadoColetaRepositorio;
import br.com.doc.ingest.domain.coleta.PosicaoColeta;
import br.com.doc.ingest.domain.coleta.ResultadoCas;
import br.com.doc.ingest.domain.coleta.ResultadoTransicao;
import br.com.doc.ingest.domain.coleta.ResultadoTroca;
import br.com.doc.ingest.domain.coleta.SituacaoCertificado;
import br.com.doc.ingest.domain.coleta.TransicoesColeta;
import br.com.doc.ingest.domain.coleta.VinculoCertificado;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class ReavaliarColetaUseCaseTest {

    private static final ChaveColeta CHAVE =
            new ChaveColeta(new FonteId("NFE_AN"), new Cnpj("11222333000181"), Ambiente.PRODUCAO);

    private record Chamada(EstadoColeta de, EstadoColeta para, String motivo, Ator ator) { }

    private static final class Repo implements EstadoColetaRepositorio {
        final LinkedList<Optional<EstadoColeta>> leituras = new LinkedList<>();
        int lidas;

        @Override public void criarSeAusente(ChaveColeta chave) { }
        @Override public Optional<PosicaoColeta> carregar(ChaveColeta chave) { return Optional.empty(); }
        @Override public ResultadoCas confirmarLote(ConfirmacaoLote c) { throw new UnsupportedOperationException(); }
        @Override public ResultadoTroca trocarCertificado(ChaveColeta c, Long e, long n) { throw new UnsupportedOperationException(); }
        @Override public List<VinculoCertificado> certificadosDoCnpj(Cnpj cnpj) { return List.of(); }

        @Override public Optional<EstadoColeta> estadoAtual(ChaveColeta chave) {
            lidas++;
            return leituras.size() > 1 ? leituras.removeFirst() : leituras.getFirst();
        }
    }

    private final Repo repo = new Repo();
    private final List<Chamada> chamadas = new ArrayList<>();
    private final LinkedList<ResultadoTransicao> respostas = new LinkedList<>();
    private boolean consentida = true;

    private final TransicoesColeta transicoes = (chave, de, para, motivo, ator) -> {
        chamadas.add(new Chamada(de, para, motivo, ator));
        return respostas.isEmpty() ? new ResultadoTransicao.Aplicada(de, para) : respostas.removeFirst();
    };

    private ReavaliarColetaUseCase caso;

    @BeforeEach
    void prepara() {
        caso = new ReavaliarColetaUseCase(chave -> consentida, transicoes, repo);
    }

    private void estadoGravado(EstadoColeta... estados) {
        for (var e : estados) {
            repo.leituras.add(Optional.of(e));
        }
    }

    @Test
    void revogacaoLevaAConsentimentoRevogado() {
        estadoGravado(EstadoColeta.ATIVO);
        consentida = false;

        var r = caso.reavaliar(CHAVE, SituacaoCertificado.VALIDO, false);

        assertThat(r).isEqualTo(new ResultadoTransicao.Aplicada(EstadoColeta.ATIVO, EstadoColeta.CONSENTIMENTO_REVOGADO));
        assertThat(chamadas).singleElement().satisfies(c -> {
            assertThat(c.ator()).isEqualTo(Ator.SISTEMA);
            assertThat(c.motivo()).isNotBlank();
        });
    }

    @Test
    void novoConsentimentoVoltaAAtivoOuAguardandoCertificado() {
        estadoGravado(EstadoColeta.CONSENTIMENTO_REVOGADO);
        caso.reavaliar(CHAVE, SituacaoCertificado.VALIDO, false);
        assertThat(chamadas.get(0).para()).isEqualTo(EstadoColeta.ATIVO);

        repo.leituras.clear();
        estadoGravado(EstadoColeta.CONSENTIMENTO_REVOGADO);
        caso.reavaliar(CHAVE, SituacaoCertificado.AUSENTE, false);
        assertThat(chamadas.get(1).para()).isEqualTo(EstadoColeta.AGUARDANDO_CERTIFICADO);
    }

    @Test
    void vencidoDoCofreLevaACertVencido() {
        estadoGravado(EstadoColeta.ATIVO);

        caso.reavaliar(CHAVE, SituacaoCertificado.VENCIDO, false);

        assertThat(chamadas).singleElement().satisfies(c -> assertThat(c.para()).isEqualTo(EstadoColeta.CERT_VENCIDO));
    }

    @Test
    void erroDefinitivoNaoSai() {
        estadoGravado(EstadoColeta.ERRO_DEFINITIVO);

        var r = caso.reavaliar(CHAVE, SituacaoCertificado.VALIDO, false);

        assertThat(r).isInstanceOf(ResultadoTransicao.SemMudanca.class);
        assertThat(chamadas).isEmpty();
    }

    @Test
    void semMudancaNaoChamaTransicionar() {
        estadoGravado(EstadoColeta.ATIVO);

        var r = caso.reavaliar(CHAVE, SituacaoCertificado.VALIDO, false);

        assertThat(r).isInstanceOf(ResultadoTransicao.SemMudanca.class);
        assertThat(chamadas).isEmpty();
    }

    @Test
    void conflitoReleUmaVezETermina() {
        estadoGravado(EstadoColeta.ATIVO, EstadoColeta.PAUSADO_PELO_CLIENTE);
        respostas.add(new ResultadoTransicao.Conflito(EstadoColeta.PAUSADO_PELO_CLIENTE));
        respostas.add(new ResultadoTransicao.Conflito(EstadoColeta.ATIVO));

        var r = caso.reavaliar(CHAVE, SituacaoCertificado.VENCIDO, false);

        assertThat(r).isInstanceOf(ResultadoTransicao.Conflito.class);
        assertThat(chamadas).hasSize(2);
        assertThat(chamadas.get(1).de()).isEqualTo(EstadoColeta.PAUSADO_PELO_CLIENTE);
        assertThat(repo.lidas).isEqualTo(2);
    }

    @Test
    void chaveInexistenteDevolveConflitoVazio() {
        repo.leituras.add(Optional.empty());

        var r = caso.reavaliar(CHAVE, SituacaoCertificado.VALIDO, false);

        assertThat(r).isEqualTo(new ResultadoTransicao.Conflito(Optional.empty()));
        assertThat(chamadas).isEmpty();
    }
}
