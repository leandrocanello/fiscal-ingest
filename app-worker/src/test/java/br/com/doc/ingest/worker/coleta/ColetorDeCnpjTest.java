package br.com.doc.ingest.worker.coleta;

import br.com.doc.ingest.domain.adapter.AdapterDescriptor;
import br.com.doc.ingest.domain.adapter.BuscarLoteResultado;
import br.com.doc.ingest.domain.adapter.BuscarUmResultado;
import br.com.doc.ingest.domain.adapter.ContextoConsulta;
import br.com.doc.ingest.domain.adapter.Credencial;
import br.com.doc.ingest.domain.adapter.Cursor;
import br.com.doc.ingest.domain.adapter.Desfecho;
import br.com.doc.ingest.domain.adapter.SourceAdapter;
import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.coleta.ColetaReivindicada;
import br.com.doc.ingest.domain.coleta.ConfirmacaoLote;
import br.com.doc.ingest.domain.coleta.EstadoColeta;
import br.com.doc.ingest.domain.coleta.EstadoColetaRepositorio;
import br.com.doc.ingest.domain.coleta.FilaColeta;
import br.com.doc.ingest.domain.coleta.PedidoReivindicacao;
import br.com.doc.ingest.domain.coleta.PosicaoColeta;
import br.com.doc.ingest.domain.coleta.ResultadoCas;
import br.com.doc.ingest.domain.coleta.ResultadoTroca;
import br.com.doc.ingest.domain.coleta.VinculoCertificado;
import br.com.doc.ingest.domain.ledger.StatusNsu;
import br.com.doc.ingest.domain.ledger.Tentativa;
import br.com.doc.ingest.domain.ledger.TipoConsulta;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.Documento;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.model.Nsu;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ColetorDeCnpjTest {

    private static final Instant AGORA = Instant.parse("2026-12-01T12:00:00Z");
    private static final Cnpj CNPJ = new Cnpj("11222333000181");
    private static final FonteId FONTE = new FonteId("fake");
    private static final ChaveColeta CHAVE = new ChaveColeta(FONTE, CNPJ, Ambiente.HOMOLOGACAO);
    private static final String SHA = "b".repeat(64);
    private static final PoliticaColeta POLITICA = new PoliticaColeta(
            Duration.ofMinutes(5), Duration.ofHours(1), Duration.ofMinutes(2), 2, Duration.ofMinutes(10));

    private final Clock clock = Clock.fixed(AGORA, ZoneOffset.UTC);
    private final AdapterRoteirizado adapter = new AdapterRoteirizado();
    private final RepositorioEmMemoria repo = new RepositorioEmMemoria();
    private final FilaEmMemoria fila = new FilaEmMemoria();
    private final RegistroTentativasEmMemoria tentativas = new RegistroTentativasEmMemoria();
    private final ColetorDeCnpj coletor =
            new ColetorDeCnpj(adapter, repo, fila, new CodecDocsColetados(), tentativas, clock, POLITICA);

    private static ColetaReivindicada reivindicada() {
        PosicaoColeta p = new PosicaoColeta(CHAVE, Cursor.inicial(), new Nsu(0), 0);
        return new ColetaReivindicada(p, "worker-1", AGORA.plusSeconds(120));
    }

    private static Documento doc(long nsu, boolean comBlob) {
        Optional<BlobRef> blob = comBlob
                ? Optional.of(new BlobRef("raw/pull/fake/" + nsu + ".xml", SHA)) : Optional.empty();
        return new Documento(UUID.randomUUID(), FONTE, CNPJ, "55", new Nsu(nsu), AGORA, "COMPLETO",
                "procNFe_v4.00", StatusNsu.BAIXADO, Optional.empty(), blob);
    }

    private static BuscarLoteResultado ok(long ultNsu, boolean temMais, String cursorOut, Documento... docs) {
        return new BuscarLoteResultado(List.of(docs), new Cursor(cursorOut), new Nsu(ultNsu), temMais,
                new Desfecho.Ok());
    }

    @Test
    void okConfirmaEntradasEMensagensNaMesmaConfirmacao() {
        adapter.enfileirar(ok(2, false, "c2", doc(1, true), doc(2, true)));

        ResultadoColeta r = coletor.coletar(reivindicada());

        assertThat(r).isEqualTo(new ResultadoColeta.Concluida(1, 2));
        assertThat(repo.confirmacoes).hasSize(1);
        ConfirmacaoLote c = repo.confirmacoes.get(0);
        assertThat(c.entradas()).hasSize(2);
        assertThat(c.mensagens()).hasSize(2);
        assertThat(c.novoCursor()).isEqualTo(new Cursor("c2"));
        assertThat(c.novoUltNsu()).isEqualTo(new Nsu(2));
        assertThat(c.entradas().get(0).blob()).isPresent();
        assertThat(c.entradas().get(0).schema()).contains("procNFe_v4.00");
    }

    @Test
    void entradasVaoOrdenadasPorNsu() {
        adapter.enfileirar(ok(9, false, "c9", doc(9, true), doc(3, true), doc(5, true)));

        coletor.coletar(reivindicada());

        assertThat(repo.confirmacoes.get(0).entradas()).extracting(e -> e.nsu().valor())
                .containsExactly(3L, 5L, 9L);
    }

    @Test
    void temMaisContinuaRenovandoOLease() {
        adapter.enfileirar(ok(1, true, "c1", doc(1, true)));
        adapter.enfileirar(ok(2, false, "c2", doc(2, true)));

        ResultadoColeta r = coletor.coletar(reivindicada());

        assertThat(r).isEqualTo(new ResultadoColeta.Concluida(2, 2));
        assertThat(fila.renovacoes).isEqualTo(2);
        assertThat(adapter.cursoresRecebidos).containsExactly(Cursor.inicial(), new Cursor("c1"));
        assertThat(repo.confirmacoes.get(1).lida().versao()).isEqualTo(1);
    }

    @Test
    void paraNoLimiteDePaginasEReagendaJa() {
        adapter.enfileirar(ok(1, true, "c1", doc(1, true)));
        adapter.enfileirar(ok(2, true, "c2", doc(2, true)));
        adapter.enfileirar(ok(3, true, "c3", doc(3, true)));

        ResultadoColeta r = coletor.coletar(reivindicada());

        assertThat(r).isEqualTo(new ResultadoColeta.LimiteDePaginas(2, 2));
        assertThat(adapter.cursoresRecebidos).hasSize(2);
        assertThat(fila.liberacoes).containsExactly(AGORA);
    }

    @Test
    void semMaisLiberaComPausaPadrao() {
        adapter.enfileirar(ok(1, false, "c1", doc(1, true)));

        coletor.coletar(reivindicada());

        assertThat(fila.liberacoes).containsExactly(AGORA.plus(POLITICA.pausaPadrao()));
    }

    @Test
    void documentoSemBlobNaoConfirma() {
        adapter.enfileirar(ok(2, false, "c2", doc(1, true), doc(2, false)));

        ResultadoColeta r = coletor.coletar(reivindicada());

        assertThat(r).isEqualTo(new ResultadoColeta.FalhaGravacao(new Nsu(2)));
        assertThat(repo.confirmacoes).isEmpty();
        assertThat(fila.liberacoes).containsExactly(AGORA.plus(POLITICA.pausaFalha()));
    }

    @Test
    void perdeuOLeaseParaAntesDeConsultar() {
        fila.renovarRetorna = false;

        ResultadoColeta r = coletor.coletar(reivindicada());

        assertThat(r).isEqualTo(new ResultadoColeta.PerdeuLease());
        assertThat(adapter.cursoresRecebidos).isEmpty();
        assertThat(repo.confirmacoes).isEmpty();
    }

    private static BuscarLoteResultado falha(Desfecho d) {
        return new BuscarLoteResultado(List.of(), Cursor.inicial(), new Nsu(0), false, d);
    }

    @Test
    void vazioRegistraBloqueioEDueNoFimDaJanela() {
        adapter.enfileirar(falha(new Desfecho.Vazio()));

        ResultadoColeta r = coletor.coletar(reivindicada());

        Instant fim = AGORA.plus(POLITICA.janelaVazio());
        assertThat(r).isEqualTo(new ResultadoColeta.Vazia(fim));
        assertThat(fila.bloqueios).containsExactly(fim);
        assertThat(fila.liberacoes).containsExactly(fim);
        assertThat(repo.confirmacoes).isEmpty();
    }

    @Test
    void vazioConfirmaSemEntradasSeOUltNsuSubiu() {
        adapter.enfileirar(new BuscarLoteResultado(List.of(), new Cursor("c7"), new Nsu(7), false, new Desfecho.Vazio()));

        coletor.coletar(reivindicada());

        assertThat(repo.confirmacoes).hasSize(1);
        assertThat(repo.confirmacoes.get(0).entradas()).isEmpty();
        assertThat(repo.confirmacoes.get(0).novoUltNsu()).isEqualTo(new Nsu(7));
    }

    @Test
    void limiteAtingidoBloqueiaEAlertaCritico() {
        adapter.enfileirar(falha(new Desfecho.LimiteAtingido(Duration.ofHours(1))));

        ResultadoColeta r = coletor.coletar(reivindicada());

        Instant fim = AGORA.plus(Duration.ofHours(1));
        assertThat(r).isEqualTo(new ResultadoColeta.LimiteAtingido(fim));
        assertThat(fila.bloqueios).containsExactly(fim);
        assertThat(fila.liberacoes).containsExactly(fim);
        assertThat(repo.confirmacoes).isEmpty();
    }

    @Test
    void indisponivelTemporarioNaoAvancaEReagendaNoRetryApos() {
        adapter.enfileirar(falha(new Desfecho.IndisponivelTemporario(Duration.ofMinutes(3))));

        ResultadoColeta r = coletor.coletar(reivindicada());

        Instant quando = AGORA.plus(Duration.ofMinutes(3));
        assertThat(r).isEqualTo(new ResultadoColeta.IndisponivelTemporario(quando));
        assertThat(fila.liberacoes).containsExactly(quando);
        assertThat(repo.confirmacoes).isEmpty();
    }

    @Test
    void servicoForaNaoAvancaEReagenda() {
        adapter.enfileirar(falha(new Desfecho.ServicoFora("109")));

        ResultadoColeta r = coletor.coletar(reivindicada());

        assertThat(r).isEqualTo(new ResultadoColeta.ServicoFora(AGORA.plus(POLITICA.pausaFalha())));
        assertThat(fila.liberacoes).containsExactly(AGORA.plus(POLITICA.pausaFalha()));
        assertThat(repo.confirmacoes).isEmpty();
    }

    @Test
    void erroAutenticacaoEDefinitivoNaoAvancamEDevolvemParaQuemChamou() {
        adapter.enfileirar(falha(new Desfecho.ErroAutenticacao("cert")));
        adapter.enfileirar(falha(new Desfecho.IndisponivelDefinitivo("schema")));

        assertThat(coletor.coletar(reivindicada())).isEqualTo(new ResultadoColeta.ErroAutenticacao("cert"));
        assertThat(coletor.coletar(reivindicada())).isEqualTo(new ResultadoColeta.IndisponivelDefinitivo("schema"));
        assertThat(repo.confirmacoes).isEmpty();
        assertThat(fila.liberacoes).hasSize(2);
    }

    @Test
    void conflitoDeVersaoParaSemRepetirAConsulta() {
        repo.proximoResultado = new ResultadoCas.ConflitoDeVersao(5);
        adapter.enfileirar(ok(1, true, "c1", doc(1, true)));
        adapter.enfileirar(ok(2, false, "c2", doc(2, true)));

        ResultadoColeta r = coletor.coletar(reivindicada());

        assertThat(r).isEqualTo(new ResultadoColeta.ConflitoDeVersao(5));
        assertThat(adapter.cursoresRecebidos).hasSize(1);
    }

    @Test
    void retrocessoRecusadoNaoConfirmaEAlerta() {
        repo.proximoResultado = new ResultadoCas.RetrocessoRecusado(new Nsu(50));
        adapter.enfileirar(ok(1, false, "c1", doc(1, true)));

        ResultadoColeta r = coletor.coletar(reivindicada());

        assertThat(r).isEqualTo(new ResultadoColeta.RetrocessoRecusado(new Nsu(50)));
        assertThat(adapter.cursoresRecebidos).hasSize(1);
    }

    // ---- trilha de tentativas (ledger_tentativa) ----

    @Test
    void registraUmaTentativaPorConsultaDeLote() {
        adapter.enfileirar(ok(1, true, "c1", doc(1, true)));
        adapter.enfileirar(ok(2, false, "c2", doc(2, true)));

        coletor.coletar(reivindicada());

        assertThat(tentativas.tentativas).hasSize(2);
        assertThat(tentativas.tentativas).allSatisfy(t -> {
            assertThat(t.chave()).isEqualTo(CHAVE);
            assertThat(t.tipo()).isEqualTo(TipoConsulta.DISTRIBUICAO);
            assertThat(t.nsuPedido()).isEmpty();
            assertThat(t.desfecho()).isEqualTo("Ok");
            assertThat(t.workerId()).isEqualTo("worker-1");
        });
    }

    @Test
    void tentativaGuardaCursorEntradaESaidaEQtdDocs() {
        var relogio = new RelogioQueAnda(AGORA);
        adapter.aoBuscar = () -> relogio.avancar(Duration.ofMillis(250));
        var comRelogio = new ColetorDeCnpj(adapter, repo, fila, new CodecDocsColetados(), tentativas,
                relogio, POLITICA);
        adapter.enfileirar(ok(1, true, "c1", doc(1, true)));
        adapter.enfileirar(ok(3, false, "c3", doc(2, true), doc(3, true)));

        comRelogio.coletar(reivindicada());

        Tentativa primeira = tentativas.tentativas.get(0);
        assertThat(primeira.cursorIn()).contains("");
        assertThat(primeira.cursorOut()).contains("c1");
        assertThat(primeira.qtdDocs()).isEqualTo(1);
        assertThat(primeira.iniciadaEm()).isEqualTo(AGORA);
        assertThat(primeira.duracaoMs()).isEqualTo(250);
        Tentativa segunda = tentativas.tentativas.get(1);
        assertThat(segunda.cursorIn()).contains("c1");
        assertThat(segunda.cursorOut()).contains("c3");
        assertThat(segunda.qtdDocs()).isEqualTo(2);
        assertThat(segunda.iniciadaEm()).isEqualTo(AGORA.plusMillis(250));
        assertThat(segunda.duracaoMs()).isEqualTo(250);
    }

    @Test
    void tentativaDeFalhaTambemEhRegistrada() {
        adapter.enfileirar(falha(new Desfecho.Vazio()));
        adapter.enfileirar(falha(new Desfecho.LimiteAtingido(Duration.ofHours(1))));
        adapter.enfileirar(falha(new Desfecho.IndisponivelTemporario(Duration.ofMinutes(3))));
        adapter.enfileirar(falha(new Desfecho.ServicoFora("109")));
        adapter.enfileirar(falha(new Desfecho.ErroAutenticacao("cert")));
        adapter.enfileirar(falha(new Desfecho.IndisponivelDefinitivo("schema")));
        adapter.enfileirar(ok(2, false, "c2", doc(1, true), doc(2, false)));

        for (int i = 0; i < 7; i++) {
            coletor.coletar(reivindicada());
        }

        assertThat(tentativas.tentativas).extracting(Tentativa::desfecho).containsExactly(
                "Vazio", "LimiteAtingido", "IndisponivelTemporario", "ServicoFora", "ErroAutenticacao",
                "IndisponivelDefinitivo", "Ok");
        // a falha de gravação (inv. 5) vem depois da consulta: a trilha fica, a confirmação não
        assertThat(tentativas.tentativas.get(6).qtdDocs()).isEqualTo(2);
        assertThat(repo.confirmacoes).isEmpty();
    }

    @Test
    void falhaDepoisDaConsultaNaoApagaATrilha() {
        repo.explodir = true;
        adapter.enfileirar(ok(1, false, "c1", doc(1, true)));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> coletor.coletar(reivindicada()))
                .isInstanceOf(IllegalStateException.class);
        assertThat(tentativas.tentativas).hasSize(1);
    }

    /** Relógio que só anda quando o teste manda. */
    static final class RelogioQueAnda extends Clock {
        private Instant agora;

        RelogioQueAnda(Instant inicio) {
            this.agora = inicio;
        }

        void avancar(Duration d) {
            agora = agora.plus(d);
        }

        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return agora; }
    }

    // ---- dublês ----

    static final class AdapterRoteirizado implements SourceAdapter {
        final Queue<BuscarLoteResultado> respostas = new ArrayDeque<>();
        final List<Cursor> cursoresRecebidos = new ArrayList<>();
        Runnable aoBuscar = () -> { };

        void enfileirar(BuscarLoteResultado r) {
            respostas.add(r);
        }

        @Override public AdapterDescriptor descritor() { throw new UnsupportedOperationException(); }
        @Override public void autenticar(Credencial credencial) { }

        @Override
        public BuscarLoteResultado buscarLote(ContextoConsulta contexto, Cursor cursor) {
            cursoresRecebidos.add(cursor);
            aoBuscar.run();
            return respostas.remove();
        }

        @Override
        public BuscarUmResultado buscarUm(FonteId fonte, Cnpj cnpj, Nsu nsu) {
            throw new UnsupportedOperationException();
        }
    }

    static final class RepositorioEmMemoria implements EstadoColetaRepositorio {
        final List<ConfirmacaoLote> confirmacoes = new ArrayList<>();
        long versao = 0;
        ResultadoCas proximoResultado;
        boolean explodir;

        @Override public void criarSeAusente(ChaveColeta chave) { }
        @Override public Optional<PosicaoColeta> carregar(ChaveColeta chave) { return Optional.empty(); }
        @Override public Optional<EstadoColeta> estadoAtual(ChaveColeta chave) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ResultadoCas confirmarLote(ConfirmacaoLote confirmacao) {
            if (explodir) {
                throw new IllegalStateException("banco fora");
            }
            if (proximoResultado != null) {
                return proximoResultado;
            }
            confirmacoes.add(confirmacao);
            versao = confirmacao.lida().versao() + 1;
            return new ResultadoCas.Aplicado(versao);
        }

        @Override
        public ResultadoTroca trocarCertificado(ChaveColeta chave, Long esperado, long novo) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<VinculoCertificado> certificadosDoCnpj(Cnpj cnpj) {
            throw new UnsupportedOperationException();
        }
    }

    static final class FilaEmMemoria implements FilaColeta {
        int renovacoes = 0;
        boolean renovarRetorna = true;
        final List<Instant> liberacoes = new ArrayList<>();
        final List<Instant> bloqueios = new ArrayList<>();

        @Override
        public List<ColetaReivindicada> reivindicar(PedidoReivindicacao pedido) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean renovar(ChaveColeta chave, String dono, Duration lease) {
            renovacoes++;
            return renovarRetorna;
        }

        @Override
        public boolean liberar(ChaveColeta chave, String dono, Instant proximoDue) {
            liberacoes.add(proximoDue);
            return true;
        }

        @Override
        public void registrarBloqueio(ChaveColeta chave, Instant bloqueadoAte) {
            bloqueios.add(bloqueadoAte);
        }
    }
}
