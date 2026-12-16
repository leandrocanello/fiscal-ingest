package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.feed.ItemFeed;
import br.com.doc.ingest.domain.feed.MudancaCatalogo;
import br.com.doc.ingest.domain.feed.PaginaFeed;
import br.com.doc.ingest.domain.feed.TipoMudanca;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import br.com.doc.ingest.domain.outbox.Publicador;
import org.jdbi.v3.core.Jdbi;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Corrida do feed (§11.3, inv. 11) num schema próprio: N escritores publicam mudanças de 2 tenants enquanto
 * leitores de cada tenant fazem {@code lerDesde(proximoDesde)} em laço, como um integrador faria. Um trigger de
 * teste faz {@code pg_sleep} aleatório (0–20 ms) depois do insert no {@code feed} e antes do commit, para alargar
 * a janela em que um {@code seq} maior pode ficar visível antes de um menor.
 *
 * <p>Escritores e leitores usam o login da aplicação (RLS e grants da V22). Os totais são conferidos como
 * superuser. Usada por {@link FeedSemBuracosPropriedadesTest} e {@link SequenciadorIngenuoDetectadoTest}.
 */
final class CorridaFeed {

    private static final Instant AGORA = Instant.parse("2026-12-11T10:00:00Z");

    final Jdbi admin;
    final Jdbi app;
    private final long[] tenants = new long[2];
    private final long[] empresas = new long[2];
    private final long[] documentos = new long[2];

    /** O que um leitor viu, na ordem em que viu. */
    record Leitura(int tenant, List<Long> seqs) { }

    /** O resultado de uma rodada: as leituras e o feed final (por tenant, em ordem de seq). */
    record Resultado(List<Leitura> leituras, List<List<Long>> finalPorTenant, List<Long> seqGlobal,
                     long distintas) {

        /** Leituras que não viram exatamente o feed final do seu tenant, em ordem e sem repetição. */
        List<Leitura> leiturasErradas() {
            return leituras.stream().filter(l -> !l.seqs().equals(finalPorTenant.get(l.tenant()))).toList();
        }
    }

    CorridaFeed(String schema) {
        UsuarioAppCatalogo.garantirPapeis();
        var ds = PostgresTestBase.dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        app = UsuarioAppCatalogo.jdbi(admin, schema);
        for (int i = 0; i < 2; i++) {
            long t = admin.withHandle(CertificadoRlsTest::novoTenant);
            tenants[i] = t;
            empresas[i] = admin.withHandle(h -> CertificadoRlsTest.novaEmpresa(h, t));
            documentos[i] = admin.withHandle(h -> FeedEsquemaTest.novoDocumento(h, t));
        }
        admin.useHandle(h -> {
            h.execute("""
                    create or replace function atraso_antes_do_commit() returns trigger language plpgsql as $$
                    begin
                      perform pg_sleep(random() * 0.02);
                      return null;
                    end $$
                    """);
            h.execute("drop trigger if exists atraso_antes_do_commit on feed");
            h.execute("""
                    create trigger atraso_antes_do_commit after insert on feed
                    for each row execute function atraso_antes_do_commit()
                    """);
            h.execute("create sequence if not exists feed_ingenuo_seq");
            h.execute("grant usage on sequence feed_ingenuo_seq to fiscal_app");
        });
    }

    void limpar() {
        admin.useHandle(h -> {
            h.execute("truncate feed");
            h.execute("update feed_sequencia set ultimo = 0 where id = 1");
            h.execute("alter sequence feed_ingenuo_seq restart");
        });
    }

    /** Mensagem {@code i} (arquivo {@code i + 1}) do tenant {@code i % 2}. */
    MensagemOutbox mensagem(int i) {
        int t = i % 2;
        TipoMudanca tipo = i % 3 == 0 ? TipoMudanca.ATUALIZADO : TipoMudanca.RECEBIDO;
        return CodecMudancaCatalogo.codificar(
                new MudancaCatalogo(tenants[t], empresas[t], documentos[t], i + 1L, tipo, AGORA));
    }

    /**
     * Roda uma corrida: cada escritor publica a sua fatia das {@code mensagens} (índice {@code % escritores}) mais
     * algumas republicações de mensagens alheias (relay pelo menos uma vez), em ordem embaralhada pela semente.
     */
    Resultado rodar(Publicador publicador, int escritores, int mensagens, int leitoresPorTenant, long semente)
            throws InterruptedException {
        var aleatorio = new Random(semente);
        List<List<MensagemOutbox>> fatias = new ArrayList<>();
        for (int e = 0; e < escritores; e++) {
            fatias.add(new ArrayList<>());
        }
        for (int i = 0; i < mensagens; i++) {
            fatias.get(i % escritores).add(mensagem(i));
            if (aleatorio.nextInt(4) == 0) {
                fatias.get(aleatorio.nextInt(escritores)).add(mensagem(i));
            }
        }
        fatias.forEach(f -> Collections.shuffle(f, aleatorio));

        var feed = new JdbiFeed(app);
        var terminou = new AtomicBoolean();
        int leitores = 2 * leitoresPorTenant;
        var largada = new CyclicBarrier(escritores + leitores);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Leitura>> leituras = new ArrayList<>();
            for (int l = 0; l < leitores; l++) {
                int t = l % 2;
                int limite = 1 + aleatorio.nextInt(5);
                leituras.add(executor.submit(() -> {
                    largada.await();
                    return ler(feed, t, limite, terminou);
                }));
            }
            List<Future<?>> escritas = new ArrayList<>();
            for (var fatia : fatias) {
                escritas.add(executor.submit(() -> {
                    largada.await();
                    fatia.forEach(publicador::publicar);
                    return null;
                }));
            }
            for (var f : escritas) {
                esperar(f);
            }
            terminou.set(true);
            List<Leitura> vistas = new ArrayList<>();
            for (var f : leituras) {
                vistas.add(esperar(f));
            }
            return new Resultado(vistas, List.of(seqsDo(0), seqsDo(1)),
                    admin.withHandle(h -> h.createQuery("select seq from feed order by seq").mapTo(Long.class).list()),
                    distintas(mensagens));
        }
    }

    /** Lê em laço até a escrita terminar; a última leitura começa depois do fim e só para quando vem vazia. */
    private Leitura ler(JdbiFeed feed, int t, int limite, AtomicBoolean terminou) {
        List<Long> vistos = new ArrayList<>();
        long desde = 0;
        while (true) {
            boolean fim = terminou.get();
            PaginaFeed pagina = feed.lerDesde(tenants[t], desde, limite);
            pagina.itens().stream().map(ItemFeed::seq).forEach(vistos::add);
            desde = pagina.proximoDesde();
            if (fim && pagina.itens().isEmpty()) {
                return new Leitura(t, vistos);
            }
        }
    }

    private List<Long> seqsDo(int t) {
        return admin.withHandle(h -> h.createQuery("select seq from feed where tenant_id = :t order by seq")
                .bind("t", tenants[t]).mapTo(Long.class).list());
    }

    private long distintas(int mensagens) {
        var chaves = new java.util.HashSet<String>();
        for (int i = 0; i < mensagens; i++) {
            chaves.add(mensagem(i).chaveIdempotencia());
        }
        return chaves.size();
    }

    private static <T> T esperar(Future<T> f) throws InterruptedException {
        try {
            return f.get();
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
    }
}
