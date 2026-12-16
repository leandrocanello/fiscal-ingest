package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.ledger.EntradaLedger;
import br.com.doc.ingest.domain.ledger.StatusNsu;
import br.com.doc.ingest.domain.ledger.Tentativa;
import br.com.doc.ingest.domain.ledger.TipoConsulta;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.model.Nsu;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** E3-S11: tentativa + ledger + {@code docs.coletados} da recuperação numa transação só (inv. 5, ADR-015). */
class JdbiRegistroRecuperacaoTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final Clock RELOGIO = Clock.fixed(Instant.parse("2026-03-01T10:00:00Z"), ZoneOffset.UTC);
    private static final ChaveColeta CHAVE =
            new ChaveColeta(new FonteId("NFE_AN"), new Cnpj("11222333000181"), Ambiente.PRODUCAO);
    private static final String SHA = "a".repeat(64);

    private Jdbi jdbi;
    private JdbiRegistroRecuperacao registro;

    @BeforeEach
    void prepara() {
        String schema = "recuperacao_" + CONTADOR.incrementAndGet();
        Migracoes.aplicar(dataSourceNoSchema(schema));
        jdbi = Jdbi.create(dataSourceNoSchema(schema));
        // Grava com o papel da aplicação (sem superuser).
        registro = new JdbiRegistroRecuperacao(Jdbi.create(dataSourceComoApp(schema)), RELOGIO);
    }

    private static Tentativa consNsu(long nsu, String desfecho) {
        return new Tentativa(CHAVE, TipoConsulta.CONS_NSU, RELOGIO.instant(), Optional.empty(), Optional.empty(),
                Optional.of(new Nsu(nsu)), desfecho, "Ok".equals(desfecho) ? 1 : 0, 80, "worker-1");
    }

    private static EntradaLedger entrada(long nsu) {
        return new EntradaLedger(new Nsu(nsu), StatusNsu.BAIXADO,
                Optional.of(new BlobRef("raw/pull/NFE_AN/" + nsu + ".xml", SHA)), Optional.of("procNFe_v4.00.xsd"));
    }

    private static MensagemOutbox mensagem(long nsu) {
        return new MensagemOutbox("docs.coletados", CHAVE.cnpj().valor(), 1,
                "docs.coletados:NFE_AN:PRODUCAO:11222333000181:" + nsu, "{\"nsu\":" + nsu + "}");
    }

    private long contar(String sql) {
        return jdbi.withHandle(h -> h.createQuery(sql).mapTo(Long.class).one());
    }

    private String texto(String sql) {
        return jdbi.withHandle(h -> h.createQuery(sql).mapTo(String.class).one());
    }

    @Test
    void gravaTentativaLedgerComTentativaIdEOutboxNaMesmaTx() {
        registro.registrar(consNsu(7, "Ok"), Optional.of(entrada(7)), Optional.of(mensagem(7)));

        long idTentativa = contar("select id from ledger_tentativa where tipo = 'CONS_NSU' and nsu_pedido = 7");
        long tentativaDoLedger = contar("select tentativa_id from ledger_nsu where nsu = 7");
        assertThat(tentativaDoLedger).isEqualTo(idTentativa);
        assertThat(texto("select status || '|' || blob_ref || '|' || sha256 || '|' || schema_doc from ledger_nsu"))
                .isEqualTo("BAIXADO|raw/pull/NFE_AN/7.xml|" + SHA + "|procNFe_v4.00.xsd");
        assertThat(texto("select topico || '|' || chave_idempotencia from outbox"))
                .isEqualTo("docs.coletados|docs.coletados:NFE_AN:PRODUCAO:11222333000181:7");
    }

    @Test
    void falhaNoOutboxDesfazLedgerETentativa() {
        jdbi.useHandle(h -> {
            h.execute("""
                    create function queda_outbox() returns trigger language plpgsql as $$
                    begin
                      raise exception 'queda simulada no outbox';
                    end $$
                    """);
            h.execute("create trigger queda_outbox before insert on outbox "
                    + "for each row execute function queda_outbox()");
        });

        assertThatThrownBy(() -> registro.registrar(consNsu(7, "Ok"), Optional.of(entrada(7)),
                Optional.of(mensagem(7))))
                .hasMessageContaining("queda simulada");

        assertThat(contar("select count(*) from ledger_tentativa")).isZero();
        assertThat(contar("select count(*) from ledger_nsu")).isZero();
        assertThat(contar("select count(*) from outbox")).isZero();
    }

    @Test
    void nsuJaNoLedgerNaoDuplicaNemPublica() {
        // O NSU chegou pela distribuição (sem mensagem com a mesma idempotência) antes da recuperação.
        jdbi.useHandle(h -> LedgerSql.inserir(h, CHAVE.fonte(), CHAVE.cnpj(), CHAVE.ambiente(),
                new EntradaLedger(new Nsu(7), StatusNsu.RESUMO), RELOGIO.instant()));

        registro.registrar(consNsu(7, "Ok"), Optional.of(entrada(7)), Optional.of(mensagem(7)));

        assertThat(contar("select count(*) from ledger_nsu")).isEqualTo(1);
        assertThat(texto("select status from ledger_nsu"))
                .isEqualTo("RESUMO");
        assertThat(contar("select count(*) from outbox")).isZero();
        // A tentativa fica na trilha mesmo assim: ela consumiu orçamento.
        assertThat(contar("select count(*) from ledger_tentativa")).isEqualTo(1);
    }

    @Test
    void soTentativaSemEntrada() {
        registro.registrar(consNsu(7, "Vazio"), Optional.empty(), Optional.empty());

        assertThat(contar("select count(*) from ledger_tentativa where desfecho = 'Vazio'")).isEqualTo(1);
        assertThat(contar("select count(*) from ledger_nsu")).isZero();
        assertThat(contar("select count(*) from outbox")).isZero();
    }
}
