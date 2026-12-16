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
import br.com.doc.ingest.domain.adapter.Desfecho;
import br.com.doc.ingest.domain.ledger.EntradaLedger;
import br.com.doc.ingest.domain.ledger.FaixaNsu;
import br.com.doc.ingest.domain.ledger.GapCalculator;
import br.com.doc.ingest.domain.ledger.NsuLedger;
import br.com.doc.ingest.domain.ledger.PoliticaRecuperacao;
import br.com.doc.ingest.domain.ledger.RegistroRecuperacao;
import br.com.doc.ingest.domain.ledger.Tentativa;
import br.com.doc.ingest.domain.ledger.TipoConsulta;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import br.com.doc.ingest.domain.usecase.RecuperarGapUseCase;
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
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Propriedades do coletor contra o fake real em modo estrito (inv. 1, 5). As propriedades "ComRecuperacao"
 * ligam a recuperação de buracos (E3-S11): o fake oculta NSUs no lote, falhas são programadas no lote e o
 * {@code Clock} anda entre os ciclos; a fila respeita o {@code bloqueado_ate}/próximo due devolvido.
 */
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

    // ---- recuperação de buracos ligada (E3-S11) ----

    private static final PoliticaRecuperacao RECUPERACAO = PoliticaRecuperacao.PADRAO.comLigada(true);
    private static final int PASSOS = 100;

    private record ExecucaoRec(FakeSourceAdapter adapter, Set<Long> ocultos, int docs, LedgerEmMemoria ledger,
                               RepoComLedger repo, RegistroTentativasEmMemoria tentativas,
                               List<ResultadoColeta> resultados) { }

    /**
     * NSUs 1..docs consecutivos; cada NSU interno (nem o primeiro nem o último: buracos fora do intervalo
     * conhecido estão fora do escopo) fica oculto no lote com probabilidade 30%. A cada passo o relógio anda
     * 5–40 min; o coletor só roda quando o due venceu; com 20% de chance o lote do passo falha.
     */
    private ExecucaoRec executarComRecuperacao(int docs, int pagina, int maxPaginas, long semente) {
        var aleatorio = new Random(semente);
        var relogio = new ColetorDeCnpjTest.RelogioQueAnda(AGORA);
        var adapter = new FakeSourceAdapter(FONTE, new BlobStoreEmMemoria(), pagina);
        adapter.modoEstrito(true);
        adapter.usarRelogio(relogio);
        Set<Long> ocultos = new TreeSet<>();
        for (int i = 1; i <= docs; i++) {
            adapter.preCarregarXml(CNPJ, new Nsu(i), "procNFe_v4.00",
                    ("<x n='" + i + "'/>").getBytes(StandardCharsets.UTF_8));
            if (i > 1 && i < docs && aleatorio.nextInt(10) < 3) {
                adapter.ocultarNoLote(CNPJ, new Nsu(i));
                ocultos.add((long) i);
            }
        }
        var ledger = new LedgerEmMemoria();
        var repo = new RepoComLedger(ledger);
        var fila = new FilaComDue();
        var tentativas = new RegistroTentativasEmMemoria();
        var codec = new CodecDocsColetados();
        var politica = new PoliticaColeta(Duration.ofMinutes(5), Duration.ofHours(1), Duration.ofMinutes(2),
                maxPaginas, Duration.ofMinutes(10), RECUPERACAO);
        var recuperar = new RecuperarGapUseCase(ledger, adapter, tentativas, ledger.registro(tentativas), codec,
                relogio, RECUPERACAO);
        var coletor = new ColetorDeCnpj(adapter, repo, fila, codec, tentativas, relogio, politica, recuperar);

        List<ResultadoColeta> resultados = new ArrayList<>();
        for (int passo = 0; passo < PASSOS; passo++) {
            if (!relogio.instant().isBefore(fila.due)) {
                adapter.programarDesfecho(CNPJ, aleatorio.nextInt(10) < 2
                        ? new Desfecho.IndisponivelTemporario(Duration.ofMinutes(3)) : null);
                resultados.add(coletor.coletar(
                        new ColetaReivindicada(repo.posicao, "w", relogio.instant().plusSeconds(120))));
            }
            relogio.avancar(Duration.ofMinutes(5 + aleatorio.nextInt(36)));
        }
        return new ExecucaoRec(adapter, ocultos, docs, ledger, repo, tentativas, resultados);
    }

    private static List<Tentativa> consNsu(ExecucaoRec e) {
        return e.tentativas().tentativas.stream().filter(t -> t.tipo() == TipoConsulta.CONS_NSU).toList();
    }

    @Property(tries = 60)
    void cursorEnviadoAFonteNuncaRecuaComRecuperacao(@ForAll @IntRange(min = 0, max = 30) int docs,
                                                     @ForAll @IntRange(min = 1, max = 5) int pagina,
                                                     @ForAll @IntRange(min = 1, max = 4) int maxPaginas,
                                                     @ForAll long semente) {
        ExecucaoRec e = executarComRecuperacao(docs, pagina, maxPaginas, semente);
        long anterior = -1;
        for (Cursor c : e.adapter().cursoresRecebidos(CNPJ)) {
            assertThat(nsuDe(c)).isGreaterThanOrEqualTo(anterior);
            anterior = nsuDe(c);
        }
        long ultAnterior = -1;
        for (long ult : e.repo().historicoUltNsu) {
            assertThat(ult).as("ultNsu do cursor nunca recua").isGreaterThanOrEqualTo(ultAnterior);
            ultAnterior = ult;
        }
        // só buracos reais são consultados, cada um uma vez (todos respondem Ok no fake)
        List<Long> pedidos = e.adapter().nsusPontuaisPedidos(CNPJ).stream().map(Nsu::valor).toList();
        assertThat(pedidos).doesNotHaveDuplicates();
        assertThat(e.ocultos()).containsAll(pedidos);
    }

    @Property(tries = 60)
    void nenhumLimiteAtingidoNoModoEstritoComRecuperacao(@ForAll @IntRange(min = 0, max = 30) int docs,
                                                         @ForAll @IntRange(min = 1, max = 5) int pagina,
                                                         @ForAll @IntRange(min = 1, max = 4) int maxPaginas,
                                                         @ForAll long semente) {
        ExecucaoRec e = executarComRecuperacao(docs, pagina, maxPaginas, semente);
        assertThat(e.resultados()).noneMatch(r -> r instanceof ResultadoColeta.LimiteAtingido);
        assertThat(e.tentativas().tentativas).extracting(Tentativa::desfecho)
                .doesNotContain("LimiteAtingido", "IndisponivelDefinitivo");
    }

    @Property(tries = 60)
    void pontuaisPorHoraNuncaPassamDoOrcamento(@ForAll @IntRange(min = 0, max = 30) int docs,
                                               @ForAll @IntRange(min = 1, max = 5) int pagina,
                                               @ForAll @IntRange(min = 1, max = 4) int maxPaginas,
                                               @ForAll long semente) {
        ExecucaoRec e = executarComRecuperacao(docs, pagina, maxPaginas, semente);
        List<Instant> instantes = consNsu(e).stream().map(Tentativa::iniciadaEm).toList();
        for (Instant fim : instantes) {
            Instant inicio = fim.minus(Duration.ofHours(1));
            long naJanela = instantes.stream().filter(i -> !i.isBefore(inicio) && !i.isAfter(fim)).count();
            assertThat(naJanela).as("consNSU na hora terminada em %s", fim)
                    .isLessThanOrEqualTo(RECUPERACAO.porCnpjPorHora());
        }
    }

    @Property(tries = 60)
    void todoNsuRecuperadoEntraNoLedgerEUmaMensagem(@ForAll @IntRange(min = 0, max = 30) int docs,
                                                    @ForAll @IntRange(min = 1, max = 5) int pagina,
                                                    @ForAll @IntRange(min = 1, max = 4) int maxPaginas,
                                                    @ForAll long semente) {
        ExecucaoRec e = executarComRecuperacao(docs, pagina, maxPaginas, semente);
        List<Long> todos = LongStream.rangeClosed(1, docs).boxed().toList();
        assertThat(e.ledger().entradas.keySet()).containsExactlyElementsOf(todos);
        Set<Long> recuperados = consNsu(e).stream().filter(t -> "Ok".equals(t.desfecho()))
                .map(t -> t.nsuPedido().orElseThrow().valor()).collect(Collectors.toCollection(TreeSet::new));
        assertThat(recuperados).isEqualTo(e.ocultos());
        // exatamente uma mensagem docs.coletados por NSU, venha do lote ou da recuperação
        Map<String, Long> porChave = e.ledger().mensagens.stream()
                .collect(Collectors.groupingBy(MensagemOutbox::chaveIdempotencia, Collectors.counting()));
        assertThat(porChave.values()).allMatch(n -> n == 1);
        assertThat(porChave).hasSize(docs);
    }

    /** Ledger + outbox em memória, com os buracos calculados pelo {@link GapCalculator} (oráculo). */
    static final class LedgerEmMemoria implements NsuLedger {
        final Map<Long, EntradaLedger> entradas = new TreeMap<>();
        final List<MensagemOutbox> mensagens = new ArrayList<>();

        /** Insere se ausente; devolve se a linha é nova (como o {@code on conflict do nothing}). */
        boolean inserir(EntradaLedger e) {
            return entradas.putIfAbsent(e.nsu().valor(), e) == null;
        }

        RegistroRecuperacao registro(RegistroTentativasEmMemoria tentativas) {
            return (tentativa, entrada, mensagem) -> {
                tentativas.registrar(tentativa);
                if (entrada.isPresent() && inserir(entrada.get())) {
                    mensagem.ifPresent(mensagens::add);
                }
            };
        }

        @Override public void registrar(FonteId fonte, Cnpj cnpj, EntradaLedger entrada) { inserir(entrada); }
        @Override public List<EntradaLedger> listarEntradas(FonteId fonte, Cnpj cnpj) {
            return List.copyOf(entradas.values());
        }

        @Override
        public List<FaixaNsu> buracos(ChaveColeta chave, Nsu teto, int limite) {
            List<FaixaNsu> faixas = new ArrayList<>();
            Long de = null;
            Long ate = null;
            for (Nsu n : new TreeSet<>(new GapCalculator().calcular(List.copyOf(entradas.values())))) {
                long v = n.valor();
                if (v > teto.valor()) {
                    break;
                }
                if (ate != null && v == ate + 1) {
                    ate = v;
                    continue;
                }
                if (de != null) {
                    faixas.add(new FaixaNsu(new Nsu(de), new Nsu(ate)));
                }
                de = v;
                ate = v;
            }
            if (de != null) {
                faixas.add(new FaixaNsu(new Nsu(de), new Nsu(ate)));
            }
            return faixas.subList(0, Math.min(limite, faixas.size()));
        }
    }

    /** Repositório com CAS real que grava entradas e mensagens do lote no {@link LedgerEmMemoria}. */
    static final class RepoComLedger implements EstadoColetaRepositorio {
        private final LedgerEmMemoria ledger;
        PosicaoColeta posicao = new PosicaoColeta(CHAVE, Cursor.inicial(), new Nsu(0), 0);
        final List<Long> historicoUltNsu = new ArrayList<>(List.of(0L));

        RepoComLedger(LedgerEmMemoria ledger) {
            this.ledger = ledger;
        }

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
            c.entradas().forEach(ledger::inserir);
            ledger.mensagens.addAll(c.mensagens());
            posicao = new PosicaoColeta(CHAVE, c.novoCursor(), c.novoUltNsu(), posicao.versao() + 1);
            historicoUltNsu.add(posicao.ultNsu().valor());
            return new ResultadoCas.Aplicado(posicao.versao());
        }

        @Override public ResultadoTroca trocarCertificado(ChaveColeta chave, Long esperado, long novo) {
            throw new UnsupportedOperationException();
        }
        @Override public List<VinculoCertificado> certificadosDoCnpj(Cnpj cnpj) {
            throw new UnsupportedOperationException();
        }
    }

    /** Fila que guarda o próximo due (liberação ou bloqueio, o que for maior). */
    static final class FilaComDue implements FilaColeta {
        Instant due = Instant.MIN;

        @Override public List<ColetaReivindicada> reivindicar(PedidoReivindicacao p) {
            throw new UnsupportedOperationException();
        }
        @Override public boolean renovar(ChaveColeta chave, String dono, Duration lease) { return true; }
        @Override public boolean liberar(ChaveColeta chave, String dono, Instant proximoDue) {
            due = proximoDue;
            return true;
        }
        @Override public void registrarBloqueio(ChaveColeta chave, Instant bloqueadoAte) {
            if (bloqueadoAte.isAfter(due)) {
                due = bloqueadoAte;
            }
        }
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
