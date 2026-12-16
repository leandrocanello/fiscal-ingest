package br.com.doc.ingest.worker.outbox;

import br.com.doc.ingest.domain.feed.MudancaCatalogo;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import br.com.doc.ingest.domain.outbox.Publicador;
import br.com.doc.ingest.infra.postgres.Migracoes;
import br.com.doc.ingest.infra.postgres.PostgresTestBase;
import br.com.doc.ingest.infra.postgres.RelayOutbox;
import br.com.doc.ingest.worker.coleta.CodecDocsColetados;
import br.com.doc.ingest.worker.push.ProcessadorRecebimento;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.Test;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Roteador do outbox por tópico (E4-S07, DA-94): tópico desconhecido lança e a mensagem fica pendente. */
class RoteadorOutboxTest {

    private static final Clock RELOGIO = Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC);
    private static final String PAYLOAD_SENSIVEL = "{\"segredo\":\"nao-pode-vazar-123\"}";

    private final List<String> docs = new ArrayList<>();
    private final List<String> push = new ArrayList<>();
    private final List<String> feed = new ArrayList<>();

    private RoteadorOutbox roteador() {
        Publicador consumidorDocs = m -> docs.add(m.chaveIdempotencia());
        Publicador processadorPush = m -> push.add(m.chaveIdempotencia());
        Publicador sequenciador = m -> feed.add(m.chaveIdempotencia());
        return new RoteadorOutbox(consumidorDocs, processadorPush, sequenciador);
    }

    private static MensagemOutbox mensagem(String topico, String chave, String idempotencia) {
        return new MensagemOutbox(topico, chave, 1, idempotencia, PAYLOAD_SENSIVEL);
    }

    @Test
    void docsColetadosVaiParaOConsumidorDeDocsColetados() {
        roteador().publicar(mensagem(CodecDocsColetados.TOPICO, "k", "d1"));

        assertThat(docs).containsExactly("d1");
        assertThat(push).isEmpty();
    }

    @Test
    void pushRecebidosVaiParaOProcessadorDeRecebimento() {
        roteador().publicar(mensagem(ProcessadorRecebimento.TOPICO, "k", "p1"));

        assertThat(push).containsExactly("p1");
        assertThat(docs).isEmpty();
    }

    @Test
    void catalogoMudancasVaiParaOSequenciadorDoFeed() {
        roteador().publicar(mensagem(MudancaCatalogo.TOPICO, "k", "c1"));

        assertThat(MudancaCatalogo.TOPICO).isEqualTo("catalogo.mudancas");
        assertThat(feed).containsExactly("c1");
        assertThat(docs).isEmpty();
        assertThat(push).isEmpty();
    }

    @Test
    void topicoDesconhecidoLancaSemEcoarOPayload() {
        assertThatThrownBy(() -> roteador().publicar(mensagem("topico.estranho", "k", "x1")))
                .isInstanceOf(TopicoDesconhecidoException.class)
                .hasMessageContaining("topico.estranho")
                .hasMessageNotContaining("nao-pode-vazar-123");
        assertThat(docs).isEmpty();
        assertThat(push).isEmpty();
        assertThat(feed).isEmpty();
    }

    @Test
    void comRelayATopicoDesconhecidoFicaPendenteEAsOutrasChavesSeguem() {
        var ds = PostgresTestBase.dataSourceNoSchema("roteador_outbox");
        Migracoes.aplicar(ds);
        Jdbi jdbi = Jdbi.create(ds);
        jdbi.useHandle(h -> h.execute("delete from outbox"));
        insere(jdbi, mensagem("topico.estranho", "k1", "x1"));
        insere(jdbi, mensagem(CodecDocsColetados.TOPICO, "k2", "d1"));
        insere(jdbi, mensagem(ProcessadorRecebimento.TOPICO, "k3", "p1"));

        var relay = new RelayOutbox(jdbi, RELOGIO, roteador(), 10);

        assertThatThrownBy(relay::publicarPendentes).isInstanceOf(TopicoDesconhecidoException.class);
        assertThat(docs).containsExactly("d1");
        assertThat(push).containsExactly("p1");
        List<String> pendentes = jdbi.withHandle(h -> h.createQuery(
                        "select chave_idempotencia from outbox where publicado_em is null")
                .mapTo(String.class).list());
        assertThat(pendentes).containsExactly("x1");
    }

    private static void insere(Jdbi jdbi, MensagemOutbox m) {
        jdbi.useHandle(h -> h.createUpdate("""
                        insert into outbox (topico, chave, versao_schema, chave_idempotencia, payload, criado_em)
                        values (:topico, :chave, 1, :idempotencia, cast(:payload as jsonb), :criadoEm)
                        """)
                .bind("topico", m.topico())
                .bind("chave", m.chave())
                .bind("idempotencia", m.chaveIdempotencia())
                .bind("payload", m.payloadJson())
                .bind("criadoEm", Timestamp.from(RELOGIO.instant()))
                .execute());
    }
}
