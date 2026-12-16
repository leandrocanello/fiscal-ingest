package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.adapter.Cursor;
import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.coleta.ConfirmacaoLote;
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
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** Inv. 1 (E3-S11): gravar uma recuperação de buraco nunca toca no {@code estado_coleta}. */
class RecuperacaoNaoMexeNoCursorTest extends PostgresTestBase {

    private static final Clock RELOGIO = Clock.fixed(Instant.parse("2026-03-01T10:00:00Z"), ZoneOffset.UTC);
    private static final ChaveColeta CHAVE =
            new ChaveColeta(new FonteId("NFE_AN"), new Cnpj("11222333000181"), Ambiente.PRODUCAO);

    @Test
    void cursorUltNsuEVersaoIntactos() {
        var ds = dataSourceNoSchema("recuperacao_cursor");
        Migracoes.aplicar(ds);
        Jdbi jdbi = Jdbi.create(ds);
        var estado = new JdbiEstadoColeta(jdbi, RELOGIO);
        estado.criarSeAusente(CHAVE);
        var lida = estado.carregar(CHAVE).orElseThrow();
        estado.confirmarLote(new ConfirmacaoLote(lida, new Cursor("20"), new Nsu(20),
                List.of(new EntradaLedger(new Nsu(5), StatusNsu.RESUMO),
                        new EntradaLedger(new Nsu(20), StatusNsu.RESUMO))));
        var antes = estado.carregar(CHAVE).orElseThrow();
        String linhaAntes = linhaEstado(jdbi);

        var registro = new JdbiRegistroRecuperacao(jdbi, RELOGIO);
        registro.registrar(
                new Tentativa(CHAVE, TipoConsulta.CONS_NSU, RELOGIO.instant(), Optional.empty(), Optional.empty(),
                        Optional.of(new Nsu(7)), "Ok", 1, 50, "worker-1"),
                Optional.of(new EntradaLedger(new Nsu(7), StatusNsu.BAIXADO,
                        Optional.of(new BlobRef("raw/7.xml", "b".repeat(64))), Optional.of("procNFe"))),
                Optional.of(new MensagemOutbox("docs.coletados", CHAVE.cnpj().valor(), 1,
                        "docs.coletados:NFE_AN:PRODUCAO:11222333000181:7", "{\"nsu\":7}")));
        registro.registrar(
                new Tentativa(CHAVE, TipoConsulta.CONS_NSU, RELOGIO.instant(), Optional.empty(), Optional.empty(),
                        Optional.of(new Nsu(8)), "Vazio", 0, 50, "worker-1"),
                Optional.empty(), Optional.empty());

        assertThat(estado.carregar(CHAVE)).contains(antes);
        assertThat(antes.cursor()).isEqualTo(new Cursor("20"));
        assertThat(antes.ultNsu()).isEqualTo(new Nsu(20));
        assertThat(linhaEstado(jdbi)).isEqualTo(linhaAntes);
    }

    private static String linhaEstado(Jdbi jdbi) {
        return jdbi.withHandle(h -> h.createQuery("select row_to_json(e)::text from estado_coleta e")
                .mapTo(String.class).one());
    }
}
