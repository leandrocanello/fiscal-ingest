package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.catalogo.Catalogo;
import br.com.doc.ingest.domain.catalogo.Confianca;
import br.com.doc.ingest.domain.catalogo.Direcao;
import br.com.doc.ingest.domain.catalogo.MetadadosDocumento;
import br.com.doc.ingest.domain.catalogo.OrigemArquivo;
import br.com.doc.ingest.domain.catalogo.ProvenienciaInformada;
import br.com.doc.ingest.domain.catalogo.RegistroArquivo;
import br.com.doc.ingest.domain.catalogo.SituacaoDocumento;
import br.com.doc.ingest.domain.catalogo.TipoArquivo;
import br.com.doc.ingest.domain.catalogo.VinculoEmpresa;
import br.com.doc.ingest.domain.model.ChaveAcesso;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Caos do caminho catálogo → outbox → relay → {@link SequenciadorFeed} (CLAUDE.md §15 item 7; §11.3; ADR-015):
 * relays concorrentes e queda entre gravar o item no feed e marcar a mensagem como publicada. Cada mudança aparece
 * exatamente uma vez no feed, na ordem do outbox por empresa, e o contador não deixa buraco. Login da aplicação.
 */
class CaosFeedTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final Instant AGORA = Instant.parse("2026-12-11T10:00:00Z");
    private static final Clock RELOGIO = Clock.fixed(AGORA, ZoneOffset.UTC);
    private static final List<ChaveAcesso> CHAVES = List.of(
            new ChaveAcesso("35260111222333000181550010000000011000000011"),
            new ChaveAcesso("35260111222333000181650010000000021000000021"));
    private static final MetadadosDocumento VAZIO = new MetadadosDocumento(Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    private static final int ARQUIVOS = 30;

    private Jdbi admin;
    private Jdbi app;
    /**
     * Outra instância para o sequenciador: o Jdbi 3.45 reaproveita o handle aberto na thread quando a mesma
     * instância é usada dentro do relay, e aí o item do feed entraria na transação do relay. Com instâncias
     * separadas o feed confirma antes de o relay marcar a mensagem — o pior caso, que este teste quer exercitar.
     */
    private Jdbi appSequenciador;
    private Catalogo catalogo;
    private long tenant;
    private long empresaA;
    private long empresaB;

    @BeforeEach
    void prepara() {
        // Schema próprio: o trigger de queda não vaza para os outros testes.
        String schema = "caos_feed_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        app = UsuarioAppCatalogo.jdbi(admin, schema);
        appSequenciador = UsuarioAppCatalogo.jdbi(admin, schema);
        catalogo = new JdbiCatalogo(app, RELOGIO);
        tenant = admin.withHandle(CertificadoRlsTest::novoTenant);
        empresaA = inserirEmpresa("11222333000181");
        empresaB = inserirEmpresa("11222333000262");
    }

    private long inserirEmpresa(String cnpj) {
        return admin.withHandle(h -> h.createUpdate("insert into empresa (tenant_id, cnpj, raiz_cnpj, razao_social, "
                        + "tipo, ambiente) values (:t, :c, substr(:c, 1, 8), 'x', 'EMPRESA', 'PRODUCAO')")
                .bind("t", tenant).bind("c", cnpj)
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    private static BlobRef blob(int i) {
        String sha = HexFormat.of().toHexDigits(i).repeat(8);
        return new BlobRef("doc/caos/" + i + ".xml.gz", sha);
    }

    private static ProvenienciaInformada upload(int i) {
        return new ProvenienciaInformada(OrigemArquivo.UPLOAD, Confianca.VALIDADO_ASSINATURA, Optional.empty(),
                Optional.of((long) i + 1), AGORA);
    }

    /**
     * Arquivo {@code i}: os dois primeiros são os XML completos (doc 0 de A e B; doc 1 só de A); os demais são
     * eventos alternando os documentos, que geram {@code ATUALIZADO} para as empresas já vinculadas.
     */
    private RegistroArquivo arquivo(int i) {
        int doc = i % 2;
        if (i < 2) {
            List<VinculoEmpresa> vinculos = doc == 0
                    ? List.of(new VinculoEmpresa(empresaA, Direcao.SAIDA), new VinculoEmpresa(empresaB, Direcao.ENTRADA))
                    : List.of(new VinculoEmpresa(empresaA, Direcao.ENTRADA));
            return new RegistroArquivo(tenant, CHAVES.get(doc), VAZIO, SituacaoDocumento.AUTORIZADA,
                    TipoArquivo.COMPLETO, Optional.empty(), Optional.empty(), blob(i), vinculos, upload(i));
        }
        return new RegistroArquivo(tenant, CHAVES.get(doc), VAZIO, SituacaoDocumento.AUTORIZADA, TipoArquivo.EVENTO,
                Optional.of("110110"), Optional.of(i), blob(i), List.of(), upload(i));
    }

    private void registrarArquivos() {
        for (int i = 0; i < ARQUIVOS; i++) {
            catalogo.registrar(arquivo(i));
        }
    }

    private long pendentes() {
        return admin.withHandle(h -> h.createQuery("select count(*) from outbox where publicado_em is null")
                .mapTo(Long.class).one());
    }

    private List<String> outboxDa(long empresa) {
        return admin.withHandle(h -> h.createQuery(
                        "select chave_idempotencia from outbox where topico = 'catalogo.mudancas' and chave = :c order by id")
                .bind("c", Long.toString(empresa)).mapTo(String.class).list());
    }

    private List<String> feedDa(long empresa) {
        return admin.withHandle(h -> h.createQuery(
                        "select origem_idempotencia from feed where empresa_id = :e order by seq")
                .bind("e", empresa).mapTo(String.class).list());
    }

    private void confereFeedCompletoSemBuracoNemDuplicata() {
        long mensagens = admin.withHandle(h -> h.createQuery("select count(*) from outbox").mapTo(Long.class).one());
        List<Long> seqs = admin.withHandle(h -> h.createQuery("select seq from feed order by seq")
                .mapTo(Long.class).list());
        long ultimo = admin.withHandle(h -> h.createQuery("select ultimo from feed_sequencia where id = 1")
                .mapTo(Long.class).one());

        assertThat(seqs).containsExactlyElementsOf(LongStream.rangeClosed(1, mensagens).boxed().toList());
        assertThat(ultimo).isEqualTo(mensagens);
        assertThat(pendentes()).isZero();
        assertThat(feedDa(empresaA)).doesNotHaveDuplicates().containsExactlyElementsOf(outboxDa(empresaA));
        assertThat(feedDa(empresaB)).doesNotHaveDuplicates().containsExactlyElementsOf(outboxDa(empresaB));
    }

    @RepeatedTest(5)
    void relayEntreCatalogoESequenciadorSemPerdaNemDuplicata() throws Exception {
        registrarArquivos();
        // 2 completos: A+B e A → 3; 28 eventos: 14 no doc 0 (A, B) e 14 no doc 1 (A) → 42. Total 45.
        assertThat(pendentes()).isEqualTo(45);

        var sequenciador = new SequenciadorFeed(appSequenciador);
        int relays = 2 + (CONTADOR.get() % 2);
        var barreira = new CyclicBarrier(relays);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futuros = new ArrayList<>();
            for (int r = 0; r < relays; r++) {
                futuros.add(pool.submit(() -> {
                    var relay = new RelayOutbox(app, RELOGIO, sequenciador, 100);
                    barreira.await();
                    while (relay.publicarPendentes() > 0 || pendentes() > 0) {
                        Thread.onSpinWait();
                    }
                    return null;
                }));
            }
            for (var f : futuros) {
                f.get();
            }
        }

        confereFeedCompletoSemBuracoNemDuplicata();
    }

    private void ligarQuedaAoMarcar() {
        admin.useHandle(h -> {
            h.execute("""
                    create function queda_ao_marcar() returns trigger language plpgsql as $$
                    begin
                      raise exception 'queda simulada ao marcar';
                    end $$
                    """);
            h.execute("""
                    create trigger queda_ao_marcar before update on outbox
                    for each row execute function queda_ao_marcar()
                    """);
        });
    }

    private long itensNoFeed() {
        return admin.withHandle(h -> h.createQuery("select count(*) from feed").mapTo(Long.class).one());
    }

    @Test
    void quedaDepoisDoFeedAntesDeMarcarPublicado() {
        registrarArquivos();
        var relay = new RelayOutbox(app, RELOGIO, new SequenciadorFeed(appSequenciador), 100);
        ligarQuedaAoMarcar();

        assertThatThrownBy(relay::publicarPendentes).hasMessageContaining("queda simulada");
        // O sequenciador já confirmou o item (transação própria); a mensagem segue pendente.
        assertThat(itensNoFeed()).isEqualTo(1);
        assertThat(pendentes()).isEqualTo(45);

        admin.useHandle(h -> h.execute("drop trigger queda_ao_marcar on outbox"));
        while (relay.publicarPendentes() > 0) {
            Thread.onSpinWait();
        }

        confereFeedCompletoSemBuracoNemDuplicata();
    }

    @Test
    void comOMesmoJdbiAQuedaAoMarcarDesfazTambemOItemDoFeed() {
        registrarArquivos();
        var relay = new RelayOutbox(app, RELOGIO, new SequenciadorFeed(app), 100);
        ligarQuedaAoMarcar();

        assertThatThrownBy(relay::publicarPendentes).hasMessageContaining("queda simulada");
        assertThat(itensNoFeed()).isZero();

        admin.useHandle(h -> h.execute("drop trigger queda_ao_marcar on outbox"));
        while (relay.publicarPendentes() > 0) {
            Thread.onSpinWait();
        }

        confereFeedCompletoSemBuracoNemDuplicata();
    }
}
