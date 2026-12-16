package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.ledger.EntradaLedger;
import br.com.doc.ingest.domain.ledger.FaixaNsu;
import br.com.doc.ingest.domain.ledger.GapCalculator;
import br.com.doc.ingest.domain.ledger.StatusNsu;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.model.Nsu;
import net.jqwik.api.*;
import net.jqwik.api.lifecycle.BeforeTry;
import org.jdbi.v3.core.Jdbi;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** As faixas calculadas no banco, expandidas, dão o mesmo conjunto que o {@link GapCalculator} (oráculo). */
class BuracosNoLedgerPropriedadesTest extends PostgresTestBase {

    private static final Clock RELOGIO = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final FonteId FONTE = new FonteId("NFE_AN");
    private static final Cnpj CNPJ = new Cnpj("11222333000181");
    private static final ChaveColeta CHAVE = new ChaveColeta(FONTE, CNPJ, Ambiente.PRODUCAO);

    private static Jdbi jdbi;
    private static JdbiNsuLedger ledger;

    private static synchronized void garantePronto() {
        if (jdbi == null) {
            var ds = dataSourceNoSchema("buracos_propriedades");
            Migracoes.aplicar(ds);
            jdbi = Jdbi.create(ds);
            ledger = new JdbiNsuLedger(jdbi, Ambiente.PRODUCAO, RELOGIO);
        }
    }

    @BeforeTry
    void limpa() {
        garantePronto();
        jdbi.useHandle(h -> h.execute("truncate ledger_nsu cascade"));
    }

    @Property(tries = 30)
    void igualAoGapCalculator(@ForAll("nsus") Set<Long> nsus,
                              @ForAll("tetos") long teto) {
        nsus.forEach(n -> ledger.registrar(FONTE, CNPJ, new EntradaLedger(new Nsu(n), StatusNsu.BAIXADO)));
        List<EntradaLedger> entradas = nsus.stream()
                .map(n -> new EntradaLedger(new Nsu(n), StatusNsu.BAIXADO)).toList();
        Set<Nsu> esperado = new GapCalculator().calcular(entradas).stream()
                .filter(n -> n.valor() <= teto)
                .collect(Collectors.toSet());

        var faixas = ledger.buracos(CHAVE, new Nsu(teto), Integer.MAX_VALUE);

        assertThat(expandir(faixas)).isEqualTo(esperado);
        for (int i = 1; i < faixas.size(); i++) {
            assertThat(faixas.get(i).de().valor()).isGreaterThan(faixas.get(i - 1).ate().valor() + 1);
        }
    }

    @Provide
    Arbitrary<Set<Long>> nsus() {
        return Arbitraries.longs().between(1, 60).set().ofMaxSize(30);
    }

    @Provide
    Arbitrary<Long> tetos() {
        return Arbitraries.oneOf(Arbitraries.longs().between(0, 70), Arbitraries.just(Long.MAX_VALUE));
    }

    private static Set<Nsu> expandir(List<FaixaNsu> faixas) {
        Set<Nsu> todos = new HashSet<>();
        for (var f : faixas) {
            for (long v = f.de().valor(); v <= f.ate().valor(); v++) {
                todos.add(new Nsu(v));
            }
        }
        return todos;
    }
}
