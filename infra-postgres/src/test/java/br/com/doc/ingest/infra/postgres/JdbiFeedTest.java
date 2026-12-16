package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.feed.ItemFeed;
import br.com.doc.ingest.domain.feed.MudancaCatalogo;
import br.com.doc.ingest.domain.feed.PaginaFeed;
import br.com.doc.ingest.domain.feed.TipoMudanca;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link JdbiFeed}: leitura do feed por {@code seq} (§11.2, §11.3), só do tenant pedido (RLS da V22).
 * Roda com o login da aplicação. Sem filtro por integrador (E5-S06).
 */
class JdbiFeedTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final Instant AGORA = Instant.parse("2026-12-11T10:00:00Z");

    private JdbiFeed feed;
    private long tenantA;
    private long tenantB;
    private long empresaA;
    private long documentoA;

    /** Feed: seq 1 (A), 2 (B), 3 (A), 4 (A), 5 (B). */
    @BeforeEach
    void prepara() {
        String schema = "jdbi_feed_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        Jdbi admin = Jdbi.create(ds);
        Jdbi app = UsuarioAppCatalogo.jdbi(admin, schema);
        tenantA = admin.withHandle(CertificadoRlsTest::novoTenant);
        tenantB = admin.withHandle(CertificadoRlsTest::novoTenant);
        empresaA = admin.withHandle(h -> CertificadoRlsTest.novaEmpresa(h, tenantA));
        long empresaB = admin.withHandle(h -> CertificadoRlsTest.novaEmpresa(h, tenantB));
        documentoA = admin.withHandle(h -> FeedEsquemaTest.novoDocumento(h, tenantA));
        long documentoB = admin.withHandle(h -> FeedEsquemaTest.novoDocumento(h, tenantB));

        var sequenciador = new SequenciadorFeed(app);
        publicar(sequenciador, tenantA, empresaA, documentoA, 1, TipoMudanca.RECEBIDO);
        publicar(sequenciador, tenantB, empresaB, documentoB, 2, TipoMudanca.RECEBIDO);
        publicar(sequenciador, tenantA, empresaA, documentoA, 3, TipoMudanca.ATUALIZADO);
        publicar(sequenciador, tenantA, empresaA, documentoA, 4, TipoMudanca.ATUALIZADO);
        publicar(sequenciador, tenantB, empresaB, documentoB, 5, TipoMudanca.ATUALIZADO);

        feed = new JdbiFeed(app);
    }

    private static void publicar(SequenciadorFeed s, long tenant, long empresa, long documento, long arquivo,
                                 TipoMudanca tipo) {
        s.publicar(CodecMudancaCatalogo.codificar(
                new MudancaCatalogo(tenant, empresa, documento, arquivo, tipo, AGORA)));
    }

    @Test
    void lerDesdeDevolveEmOrdemDeSeqAteOLimite() {
        PaginaFeed pagina = feed.lerDesde(tenantA, 1, 1);

        assertThat(pagina.itens()).containsExactly(
                new ItemFeed(3, empresaA, documentoA, TipoMudanca.ATUALIZADO, AGORA));

        PaginaFeed resto = feed.lerDesde(tenantA, pagina.proximoDesde(), 500);
        assertThat(resto.itens()).extracting(ItemFeed::seq).containsExactly(4L);
    }

    @Test
    void lerDesdeZeroComecaDoPrimeiro() {
        PaginaFeed pagina = feed.lerDesde(tenantA, 0, 500);

        assertThat(pagina.itens()).extracting(ItemFeed::seq).containsExactly(1L, 3L, 4L);
        assertThat(pagina.itens().get(0))
                .isEqualTo(new ItemFeed(1, empresaA, documentoA, TipoMudanca.RECEBIDO, AGORA));
    }

    @Test
    void naoDevolveItemDeOutroTenant() {
        assertThat(feed.lerDesde(tenantB, 0, 500).itens()).extracting(ItemFeed::seq).containsExactly(2L, 5L);
        assertThat(feed.lerDesde(tenantA, 0, 500).itens()).extracting(ItemFeed::seq).doesNotContain(2L, 5L);
    }

    @Test
    void proximoDesdeEhOUltimoSeqLidoOuODesdeSeVazio() {
        assertThat(feed.lerDesde(tenantA, 0, 2).proximoDesde()).isEqualTo(3);
        assertThat(feed.lerDesde(tenantA, 3, 500).proximoDesde()).isEqualTo(4);

        PaginaFeed vazia = feed.lerDesde(tenantA, 4, 500);
        assertThat(vazia.itens()).isEmpty();
        assertThat(vazia.proximoDesde()).isEqualTo(4);

        PaginaFeed alemDoFim = feed.lerDesde(tenantA, 99, 500);
        assertThat(alemDoFim.itens()).isEmpty();
        assertThat(alemDoFim.proximoDesde()).isEqualTo(99);
    }

    @Test
    void limiteForaDeUmAQuinhentosRecusado() {
        for (int limite : new int[] {0, -1, 501}) {
            assertThatThrownBy(() -> feed.lerDesde(tenantA, 0, limite))
                    .as("limite %d", limite)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> feed.lerDesde(tenantA, -1, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThat(feed.lerDesde(tenantA, 0, 1).itens()).hasSize(1);
        assertThat(feed.lerDesde(tenantA, 0, 500).itens()).hasSize(3);
    }
}
