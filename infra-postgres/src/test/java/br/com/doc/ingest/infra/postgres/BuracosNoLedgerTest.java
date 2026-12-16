package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.ledger.EntradaLedger;
import br.com.doc.ingest.domain.ledger.FaixaNsu;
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
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** Buracos do ledger calculados no banco (E3-S11): faixas compactadas entre NSUs conhecidos. */
class BuracosNoLedgerTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final Clock RELOGIO = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final FonteId FONTE = new FonteId("NFE_AN");
    private static final Cnpj CNPJ = new Cnpj("11222333000181");
    private static final ChaveColeta CHAVE = new ChaveColeta(FONTE, CNPJ, Ambiente.PRODUCAO);
    private static final Nsu SEM_TETO = new Nsu(Long.MAX_VALUE);

    private Jdbi jdbi;
    private JdbiNsuLedger ledger;

    @BeforeEach
    void prepara() {
        var ds = dataSourceNoSchema("buracos_" + CONTADOR.incrementAndGet());
        Migracoes.aplicar(ds);
        jdbi = Jdbi.create(ds);
        ledger = new JdbiNsuLedger(jdbi, Ambiente.PRODUCAO, RELOGIO);
    }

    private void registra(long... nsus) {
        for (long n : nsus) {
            ledger.registrar(FONTE, CNPJ, new EntradaLedger(new Nsu(n), StatusNsu.BAIXADO));
        }
    }

    private static FaixaNsu f(long de, long ate) {
        return new FaixaNsu(new Nsu(de), new Nsu(ate));
    }

    @Test
    void faixasCompactadasEntreNsusConhecidos() {
        registra(3, 4, 8, 9, 11, 20);
        // outro ambiente e outro CNPJ não interferem
        new JdbiNsuLedger(jdbi, Ambiente.HOMOLOGACAO, RELOGIO)
                .registrar(FONTE, CNPJ, new EntradaLedger(new Nsu(6), StatusNsu.BAIXADO));
        ledger.registrar(FONTE, new Cnpj("99888777000100"), new EntradaLedger(new Nsu(15), StatusNsu.BAIXADO));

        assertThat(ledger.buracos(CHAVE, SEM_TETO, 100))
                .containsExactly(f(5, 7), f(10, 10), f(12, 19));
    }

    @Test
    void respeitaOTeto() {
        registra(1, 5, 10, 20);

        assertThat(ledger.buracos(CHAVE, new Nsu(7), 100)).containsExactly(f(2, 4), f(6, 7));
        assertThat(ledger.buracos(CHAVE, new Nsu(5), 100)).containsExactly(f(2, 4));
        assertThat(ledger.buracos(CHAVE, new Nsu(1), 100)).isEmpty();
    }

    @Test
    void respeitaOLimite() {
        registra(1, 3, 5, 7, 9);

        assertThat(ledger.buracos(CHAVE, SEM_TETO, 2)).containsExactly(f(2, 2), f(4, 4));
        assertThat(ledger.buracos(CHAVE, SEM_TETO, 0)).isEmpty();
    }

    @Test
    void ledgerVazioSemBuracos() {
        assertThat(ledger.buracos(CHAVE, SEM_TETO, 100)).isEmpty();
        registra(7);
        assertThat(ledger.buracos(CHAVE, SEM_TETO, 100)).isEmpty();
    }
}
