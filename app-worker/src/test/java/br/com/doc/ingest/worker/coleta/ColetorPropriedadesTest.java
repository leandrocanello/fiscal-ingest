package br.com.doc.ingest.worker.coleta;

import br.com.doc.ingest.adapter.fake.BlobStoreEmMemoria;
import br.com.doc.ingest.adapter.fake.FakeSourceAdapter;
import br.com.doc.ingest.domain.adapter.Cursor;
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
import br.com.doc.ingest.domain.ledger.EntradaLedger;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.model.Nsu;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** Propriedades do coletor contra o fake real em modo estrito (inv. 1, 5). */
class ColetorPropriedadesTest {

    private static final Instant AGORA = Instant.parse("2026-12-01T12:00:00Z");
    private static final Cnpj CNPJ = new Cnpj("11222333000181");
    private static final FonteId FONTE = new FonteId("fake");
    private static final ChaveColeta CHAVE = new ChaveColeta(FONTE, CNPJ, Ambiente.HOMOLOGACAO);

    /** Roda ciclos até o Vazio; devolve os resultados. */
    private record Execucao(FakeSourceAdapter adapter, Repo repo, List<ResultadoColeta> resultados) { }

    private Execucao executar(int totalDocs, int pagina, int maxPaginas) {
        var blobs = new BlobStoreEmMemoria();
        var adapter = new FakeSourceAdapter(FONTE, blobs, pagina);
        adapter.modoEstrito(true);
        for (int i = 1; i <= totalDocs; i++) {
            adapter.preCarregarXml(CNPJ, new Nsu(i * 3L), "procNFe_v4.00",
                    ("<x n='" + i + "'/>").getBytes(StandardCharsets.UTF_8));
        }
        var repo = new Repo();
        var fila = new Fila();
        var politica = new PoliticaColeta(Duration.ofMinutes(5), Duration.ofHours(1), Duration.ofMinutes(2),
                maxPaginas, Duration.ofMinutes(10));
        var coletor = new ColetorDeCnpj(adapter, repo, fila, new CodecDocsColetados(), new RegistroTentativasEmMemoria(),
                Clock.fixed(AGORA, ZoneOffset.UTC), politica);
        List<ResultadoColeta> resultados = new ArrayList<>();
        for (int ciclo = 0; ciclo < totalDocs + 5; ciclo++) {
            var r = coletor.coletar(new ColetaReivindicada(repo.posicao, "w", AGORA.plusSeconds(120)));
            resultados.add(r);
            if (r instanceof ResultadoColeta.Vazia) {
                break;
            }
        }
        return new Execucao(adapter, repo, resultados);
    }

    private static long nsuDe(Cursor c) {
        return c.token().isEmpty() ? 0 : Long.parseLong(c.token());
    }

    @Property(tries = 100)
    void cursorEnviadoAFonteNuncaRecua(@ForAll @IntRange(min = 0, max = 30) int docs,
                                       @ForAll @IntRange(min = 1, max = 5) int pagina,
                                       @ForAll @IntRange(min = 1, max = 4) int maxPaginas) {
        Execucao e = executar(docs, pagina, maxPaginas);
        long anterior = -1;
        for (Cursor c : e.adapter().cursoresRecebidos(CNPJ)) {
            assertThat(nsuDe(c)).isGreaterThanOrEqualTo(anterior);
            anterior = nsuDe(c);
        }
    }

    @Property(tries = 100)
    void todoNsuServidoEntraNoLedgerUmaVez(@ForAll @IntRange(min = 0, max = 30) int docs,
                                           @ForAll @IntRange(min = 1, max = 5) int pagina,
                                           @ForAll @IntRange(min = 1, max = 4) int maxPaginas) {
        Execucao e = executar(docs, pagina, maxPaginas);
        List<Long> esperado = new ArrayList<>();
        for (int i = 1; i <= docs; i++) {
            esperado.add(i * 3L);
        }
        assertThat(e.repo().nsusGravados).containsExactlyElementsOf(esperado);
    }

    @Property(tries = 100)
    void nenhumLimiteAtingidoNoModoEstrito(@ForAll @IntRange(min = 0, max = 30) int docs,
                                           @ForAll @IntRange(min = 1, max = 5) int pagina,
                                           @ForAll @IntRange(min = 1, max = 4) int maxPaginas) {
        Execucao e = executar(docs, pagina, maxPaginas);
        assertThat(e.resultados()).noneMatch(r -> r instanceof ResultadoColeta.LimiteAtingido);
        assertThat(e.resultados().get(e.resultados().size() - 1)).isInstanceOf(ResultadoColeta.Vazia.class);
    }

    // ---- dublês: repositório com CAS real em memória ----

    static final class Repo implements EstadoColetaRepositorio {
        PosicaoColeta posicao = new PosicaoColeta(CHAVE, Cursor.inicial(), new Nsu(0), 0);
        final List<Long> nsusGravados = new ArrayList<>();

        @Override public void criarSeAusente(ChaveColeta chave) { }
        @Override public Optional<PosicaoColeta> carregar(ChaveColeta chave) { return Optional.of(posicao); }
        @Override public Optional<EstadoColeta> estadoAtual(ChaveColeta chave) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ResultadoCas confirmarLote(ConfirmacaoLote c) {
            if (c.lida().versao() != posicao.versao()) {
                return new ResultadoCas.ConflitoDeVersao(posicao.versao());
            }
            if (posicao.ultNsu().ehMaiorQue(c.novoUltNsu())) {
                return new ResultadoCas.RetrocessoRecusado(posicao.ultNsu());
            }
            for (EntradaLedger e : c.entradas()) {
                nsusGravados.add(e.nsu().valor());
            }
            posicao = new PosicaoColeta(CHAVE, c.novoCursor(), c.novoUltNsu(), posicao.versao() + 1);
            return new ResultadoCas.Aplicado(posicao.versao());
        }

        @Override public ResultadoTroca trocarCertificado(ChaveColeta chave, Long esperado, long novo) {
            throw new UnsupportedOperationException();
        }
        @Override public List<VinculoCertificado> certificadosDoCnpj(Cnpj cnpj) {
            throw new UnsupportedOperationException();
        }
    }

    static final class Fila implements FilaColeta {
        @Override public List<ColetaReivindicada> reivindicar(PedidoReivindicacao p) {
            throw new UnsupportedOperationException();
        }
        @Override public boolean renovar(ChaveColeta chave, String dono, Duration lease) { return true; }
        @Override public boolean liberar(ChaveColeta chave, String dono, Instant proximoDue) { return true; }
        @Override public void registrarBloqueio(ChaveColeta chave, Instant bloqueadoAte) { }
    }
}
