package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.ledger.EntradaLedger;
import br.com.doc.ingest.domain.ledger.StatusNsu;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.model.Nsu;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class JdbiNsuLedgerTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final Clock RELOGIO = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final FonteId FONTE = new FonteId("NFE_AN");
    private static final Cnpj CNPJ = new Cnpj("11222333000181");

    private Jdbi jdbi;
    private JdbiNsuLedger ledger;

    @BeforeEach
    void prepara() {
        var ds = dataSourceNoSchema("ledger_" + CONTADOR.incrementAndGet());
        Migracoes.aplicar(ds);
        jdbi = Jdbi.create(ds);
        ledger = new JdbiNsuLedger(jdbi, Ambiente.PRODUCAO, RELOGIO);
    }

    private static EntradaLedger e(long nsu, StatusNsu s) {
        return new EntradaLedger(new Nsu(nsu), s);
    }

    @Test
    void registrarEListarDevolveEmOrdemDeNsu() {
        ledger.registrar(FONTE, CNPJ, e(3, StatusNsu.EVENTO));
        ledger.registrar(FONTE, CNPJ, e(1, StatusNsu.BAIXADO));
        ledger.registrar(FONTE, CNPJ, e(2, StatusNsu.RESUMO));

        assertThat(ledger.listarEntradas(FONTE, CNPJ)).containsExactly(
                e(1, StatusNsu.BAIXADO), e(2, StatusNsu.RESUMO), e(3, StatusNsu.EVENTO));
    }

    @Test
    void listarFiltraPorFonteCnpjEAmbiente() {
        var outraFonte = new FonteId("CTE_AN");
        var outroCnpj = new Cnpj("99888777000100");
        var homologacao = new JdbiNsuLedger(jdbi, Ambiente.HOMOLOGACAO, RELOGIO);
        ledger.registrar(FONTE, CNPJ, e(1, StatusNsu.BAIXADO));
        ledger.registrar(outraFonte, CNPJ, e(2, StatusNsu.BAIXADO));
        ledger.registrar(FONTE, outroCnpj, e(3, StatusNsu.BAIXADO));
        homologacao.registrar(FONTE, CNPJ, e(4, StatusNsu.BAIXADO));

        assertThat(ledger.listarEntradas(FONTE, CNPJ)).containsExactly(e(1, StatusNsu.BAIXADO));
        assertThat(homologacao.listarEntradas(FONTE, CNPJ)).containsExactly(e(4, StatusNsu.BAIXADO));
    }

    @Test
    void reregistrarMesmoNsuNaoFalhaNemDuplica() {
        ledger.registrar(FONTE, CNPJ, e(1, StatusNsu.BAIXADO));
        ledger.registrar(FONTE, CNPJ, e(1, StatusNsu.BAIXADO));

        assertThat(ledger.listarEntradas(FONTE, CNPJ)).hasSize(1);
    }

    @Test
    void reregistrarComStatusDiferenteMantemOPrimeiro() {
        ledger.registrar(FONTE, CNPJ, e(1, StatusNsu.RESUMO));
        ledger.registrar(FONTE, CNPJ, e(1, StatusNsu.BAIXADO));

        assertThat(ledger.listarEntradas(FONTE, CNPJ)).isEqualTo(List.of(e(1, StatusNsu.RESUMO)));
    }

    private static final String SHA = "a".repeat(64);

    private record LinhaBlob(String blobRef, String sha256, String schema, String chave, Long tentativa) {
    }

    private LinhaBlob linha(long nsu) {
        return jdbi.withHandle(h -> h.createQuery(
                        "select blob_ref, sha256, schema_doc, chave_acesso, tentativa_id from ledger_nsu where nsu = :n")
                .bind("n", nsu)
                .map((rs, c) -> new LinhaBlob(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), (Long) rs.getObject(5)))
                .one());
    }

    @Test
    void gravaBlobShaESchema() {
        var entrada = new EntradaLedger(new Nsu(1), StatusNsu.BAIXADO,
                Optional.of(new BlobRef("raw/pull/x.xml", SHA)), Optional.of("procNFe_v4.00"));
        ledger.registrar(FONTE, CNPJ, entrada);

        assertThat(linha(1)).isEqualTo(new LinhaBlob("raw/pull/x.xml", SHA, "procNFe_v4.00", null, null));
    }

    @Test
    void entradaSemBlobGravaNulos() {
        ledger.registrar(FONTE, CNPJ, e(1, StatusNsu.GAP));

        assertThat(linha(1)).isEqualTo(new LinhaBlob(null, null, null, null, null));
    }

    @Test
    void reinserirMesmoNsuEhNoOp() {
        ledger.registrar(FONTE, CNPJ, new EntradaLedger(new Nsu(1), StatusNsu.BAIXADO,
                Optional.of(new BlobRef("a.xml", SHA)), Optional.of("s1")));
        ledger.registrar(FONTE, CNPJ, new EntradaLedger(new Nsu(1), StatusNsu.RESUMO,
                Optional.of(new BlobRef("b.xml", "b".repeat(64))), Optional.of("s2")));

        assertThat(linha(1)).isEqualTo(new LinhaBlob("a.xml", SHA, "s1", null, null));
    }

    @Test
    void idDoNsuDevolveALinha() {
        ledger.registrar(FONTE, CNPJ, e(5, StatusNsu.BAIXADO));
        var esperado = jdbi.withHandle(h -> h.createQuery("select id from ledger_nsu where nsu = 5")
                .mapTo(Long.class).one());

        assertThat(ledger.idDoNsu(chave(Ambiente.PRODUCAO), new Nsu(5))).hasValue(esperado);
    }

    @Test
    void idDoNsuAusenteDevolveVazio() {
        assertThat(ledger.idDoNsu(chave(Ambiente.PRODUCAO), new Nsu(9))).isEmpty();
    }

    @Test
    void idDoNsuSeparaAmbiente() {
        ledger.registrar(FONTE, CNPJ, e(5, StatusNsu.BAIXADO));

        assertThat(ledger.idDoNsu(chave(Ambiente.HOMOLOGACAO), new Nsu(5))).isEmpty();
    }

    private static br.com.doc.ingest.domain.coleta.ChaveColeta chave(Ambiente a) {
        return new br.com.doc.ingest.domain.coleta.ChaveColeta(FONTE, CNPJ, a);
    }
}
