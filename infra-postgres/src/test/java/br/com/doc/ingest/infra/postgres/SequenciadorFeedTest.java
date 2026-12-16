package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.feed.MudancaCatalogo;
import br.com.doc.ingest.domain.feed.TipoMudanca;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link SequenciadorFeed} (§11.3, ADR-020, DA-77): {@code seq = último + 1} pelo contador de linha única,
 * idempotente pela chave da mensagem. Roda com o login da aplicação (RLS e grants da V22 valendo).
 */
class SequenciadorFeedTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final Instant AGORA = Instant.parse("2026-12-11T10:00:00Z");

    private Jdbi admin;
    private SequenciadorFeed sequenciador;
    private long[] tenants;
    private long[] empresas;
    private long[] documentos;

    @BeforeEach
    void prepara() {
        String schema = "seq_feed_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        Jdbi app = UsuarioAppCatalogo.jdbi(admin, schema);
        tenants = new long[3];
        empresas = new long[3];
        documentos = new long[3];
        for (int i = 0; i < 3; i++) {
            long t = admin.withHandle(CertificadoRlsTest::novoTenant);
            tenants[i] = t;
            empresas[i] = admin.withHandle(h -> CertificadoRlsTest.novaEmpresa(h, t));
            documentos[i] = admin.withHandle(h -> FeedEsquemaTest.novoDocumento(h, t));
        }
        sequenciador = new SequenciadorFeed(app);
    }

    private MensagemOutbox mensagem(int i, long arquivoId, TipoMudanca tipo) {
        return CodecMudancaCatalogo.codificar(
                new MudancaCatalogo(tenants[i], empresas[i], documentos[i], arquivoId, tipo, AGORA));
    }

    private long ultimo() {
        return admin.withHandle(h -> h.createQuery("select ultimo from feed_sequencia where id = 1")
                .mapTo(Long.class).one());
    }

    private long itens() {
        return admin.withHandle(h -> h.createQuery("select count(*) from feed").mapTo(Long.class).one());
    }

    @Test
    void publicarGravaItemComSeqUm() {
        MensagemOutbox m = mensagem(0, 10, TipoMudanca.RECEBIDO);

        sequenciador.publicar(m);

        var item = admin.withHandle(h -> h.createQuery("select seq, tenant_id, empresa_id, documento_id, tipo_mudanca, "
                        + "ocorrido_em, origem_idempotencia from feed")
                .mapToMap().one());
        assertThat(item).containsEntry("seq", 1L)
                .containsEntry("tenant_id", tenants[0])
                .containsEntry("empresa_id", empresas[0])
                .containsEntry("documento_id", documentos[0])
                .containsEntry("tipo_mudanca", "RECEBIDO")
                .containsEntry("origem_idempotencia", m.chaveIdempotencia());
        assertThat(((java.sql.Timestamp) item.get("ocorrido_em")).toInstant()).isEqualTo(AGORA);
        assertThat(ultimo()).isEqualTo(1);
    }

    @Test
    void seqEhUltimoMaisUmSemBuraco() {
        sequenciador.publicar(mensagem(0, 10, TipoMudanca.RECEBIDO));
        sequenciador.publicar(mensagem(1, 11, TipoMudanca.RECEBIDO));
        sequenciador.publicar(mensagem(2, 12, TipoMudanca.ATUALIZADO));

        List<Long> tenantsPorSeq = admin.withHandle(h -> h.createQuery("select tenant_id from feed order by seq")
                .mapTo(Long.class).list());
        List<Long> seqs = admin.withHandle(h -> h.createQuery("select seq from feed order by seq")
                .mapTo(Long.class).list());
        assertThat(seqs).containsExactly(1L, 2L, 3L);
        assertThat(tenantsPorSeq).containsExactly(tenants[0], tenants[1], tenants[2]);
        assertThat(ultimo()).isEqualTo(3);
    }

    @Test
    void republicacaoNaoDuplicaItem() {
        MensagemOutbox m = mensagem(0, 10, TipoMudanca.RECEBIDO);

        sequenciador.publicar(m);
        sequenciador.publicar(m);

        assertThat(itens()).isEqualTo(1);
        assertThat(ultimo()).isEqualTo(1);

        sequenciador.publicar(mensagem(1, 11, TipoMudanca.RECEBIDO));
        long maxSeq = admin.withHandle(h -> h.createQuery("select max(seq) from feed").mapTo(Long.class).one());
        assertThat(maxSeq).isEqualTo(2);
    }

    @Test
    void topicoDiferenteRecusado() {
        MensagemOutbox base = mensagem(0, 10, TipoMudanca.RECEBIDO);
        MensagemOutbox outro = new MensagemOutbox("docs.coletados", base.chave(), 1,
                base.chaveIdempotencia(), base.payloadJson());

        assertThatThrownBy(() -> sequenciador.publicar(outro)).isInstanceOf(IllegalArgumentException.class);

        assertThat(itens()).isZero();
        assertThat(ultimo()).isZero();
    }

    @Test
    void payloadSemCampoObrigatorioRecusado() {
        MensagemOutbox base = mensagem(0, 10, TipoMudanca.RECEBIDO);
        for (String campo : List.of("tenant_id", "empresa_id", "documento_id", "tipo", "ocorrido_em")) {
            String payload = base.payloadJson().replace("\"" + campo + "\"", "\"x_" + campo + "\"");
            MensagemOutbox sem = new MensagemOutbox(base.topico(), base.chave(), 1,
                    base.chaveIdempotencia(), payload);

            assertThatThrownBy(() -> sequenciador.publicar(sem))
                    .as(campo)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining(campo);
        }

        assertThat(itens()).isZero();
        assertThat(ultimo()).isZero();
    }
}
