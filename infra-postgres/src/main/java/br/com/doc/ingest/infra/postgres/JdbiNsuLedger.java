package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.ledger.EntradaLedger;
import br.com.doc.ingest.domain.ledger.FaixaNsu;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.ledger.LocalizadorLedger;
import br.com.doc.ingest.domain.ledger.NsuLedger;
import br.com.doc.ingest.domain.ledger.StatusNsu;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.model.Nsu;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;

import java.time.Clock;
import java.util.List;
import java.util.OptionalLong;

/**
 * {@link NsuLedger} em Postgres. Append-only e idempotente: reinserir o mesmo NSU é no-op
 * e o primeiro status registrado prevalece (ADR-005, invariantes 5 e 6).
 */
public final class JdbiNsuLedger implements NsuLedger, LocalizadorLedger {

    private final Jdbi jdbi;
    private final Ambiente ambiente;
    private final Clock clock;

    public JdbiNsuLedger(Jdbi jdbi, Ambiente ambiente, Clock clock) {
        this.jdbi = jdbi;
        this.ambiente = ambiente;
        this.clock = clock;
    }

    @Override
    public void registrar(FonteId fonte, Cnpj cnpj, EntradaLedger entrada) {
        jdbi.useHandle(h -> LedgerSql.inserir(h, fonte, cnpj, ambiente, entrada, clock.instant()));
    }

    @Override
    public List<EntradaLedger> listarEntradas(FonteId fonte, Cnpj cnpj) {
        return jdbi.withHandle(h -> h.createQuery("""
                        select nsu, status from ledger_nsu
                        where fonte = :fonte and cnpj_consultado = :cnpj and ambiente = :ambiente
                        order by nsu
                        """)
                .bind("fonte", fonte.id())
                .bind("cnpj", cnpj.valor())
                .bind("ambiente", ambiente.name())
                .map((rs, ctx) -> new EntradaLedger(
                        new Nsu(rs.getLong("nsu")), StatusNsu.valueOf(rs.getString("status"))))
                .list());
    }

    @Override
    public OptionalLong idDoNsu(ChaveColeta chave, Nsu nsu) {
        return jdbi.withHandle(h -> h.createQuery("""
                        select id from ledger_nsu
                        where fonte = :fonte and cnpj_consultado = :cnpj and ambiente = :ambiente and nsu = :nsu
                        """)
                .bind("fonte", chave.fonte().id())
                .bind("cnpj", chave.cnpj().valor())
                .bind("ambiente", chave.ambiente().name())
                .bind("nsu", nsu.valor())
                .mapTo(Long.class)
                .findOne()
                .map(OptionalLong::of)
                .orElseGet(OptionalLong::empty));
    }

    /**
     * Buracos via {@code lead(nsu) over (order by nsu)}: cada NSU conhecido seguido de um vizinho
     * maior que {@code nsu + 1} abre a faixa {@code [nsu + 1, proximo - 1]}, cortada no teto.
     * Usa o índice único {@code (fonte, cnpj_consultado, ambiente, nsu)}; não carrega o ledger.
     */
    @Override
    public List<FaixaNsu> buracos(ChaveColeta chave, Nsu teto, int limite) {
        if (limite <= 0) {
            return List.of();
        }
        return jdbi.withHandle(h -> buracos(h, chave, teto, limite));
    }

    /** Mesma consulta de {@link #buracos(ChaveColeta, Nsu, int)} num handle já aberto (usada pelo relatório). */
    static List<FaixaNsu> buracos(Handle h, ChaveColeta chave, Nsu teto, int limite) {
        if (limite <= 0) {
            return List.of();
        }
        return h.createQuery("""
                        select nsu + 1 as de, least(proximo - 1, :teto) as ate
                        from (select nsu, lead(nsu) over (order by nsu) as proximo
                              from ledger_nsu
                              where fonte = :fonte and cnpj_consultado = :cnpj and ambiente = :ambiente) t
                        where proximo > nsu + 1 and nsu < :teto
                        order by nsu
                        limit :limite
                        """)
                .bind("fonte", chave.fonte().id())
                .bind("cnpj", chave.cnpj().valor())
                .bind("ambiente", chave.ambiente().name())
                .bind("teto", teto.valor())
                .bind("limite", limite)
                .map((rs, ctx) -> new FaixaNsu(new Nsu(rs.getLong("de")), new Nsu(rs.getLong("ate"))))
                .list();
    }
}
