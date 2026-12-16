package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.ledger.ConsultaRelatorioNsu;
import br.com.doc.ingest.domain.ledger.FaixaNsu;
import br.com.doc.ingest.domain.ledger.PoliticaRecuperacao;
import br.com.doc.ingest.domain.ledger.RelatorioNsu;
import br.com.doc.ingest.domain.ledger.RelatorioNsu.BuracoAberto;
import br.com.doc.ingest.domain.ledger.StatusNsu;
import br.com.doc.ingest.domain.model.Nsu;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jdbi.v3.core.statement.Query;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/**
 * {@link ConsultaRelatorioNsu} em Postgres (E3-S11): lê {@code ledger_nsu}, {@code ledger_tentativa} e
 * {@code estado_coleta}, tudo numa transação só de leitura. Nunca seleciona {@code blob_ref}, {@code sha256},
 * {@code chave_acesso} nem {@code schema_doc} (inv. 3 e 13).
 */
public final class JdbiRelatorioNsu implements ConsultaRelatorioNsu {

    private static final Nsu SEM_TETO = new Nsu(Long.MAX_VALUE);

    private final Jdbi jdbi;
    private final Clock clock;
    private final PoliticaRecuperacao politica;
    private final int limiteBuracos;

    /**
     * @param politica      dá o {@code maxVazios} que torna um NSU "esgotado" (D4)
     * @param limiteBuracos máximo de faixas de buraco aberto no relatório
     */
    public JdbiRelatorioNsu(Jdbi jdbi, Clock clock, PoliticaRecuperacao politica, int limiteBuracos) {
        this.jdbi = Objects.requireNonNull(jdbi, "jdbi");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.politica = Objects.requireNonNull(politica, "politica");
        if (limiteBuracos < 0) {
            throw new IllegalArgumentException("limiteBuracos negativo: " + limiteBuracos);
        }
        this.limiteBuracos = limiteBuracos;
    }

    private record Faixa(Optional<Nsu> menor, Optional<Nsu> maior) {
    }

    private record Estado(Optional<Nsu> ultNsu, Optional<Instant> bloqueadoAte) {
    }

    private record Vazios(int quantidade, Instant ultimo) {
    }

    @Override
    public RelatorioNsu gerar(ChaveColeta chave, Instant desde) {
        Objects.requireNonNull(chave, "chave");
        Objects.requireNonNull(desde, "desde");
        Instant agora = clock.instant();
        return jdbi.inTransaction(h -> {
            h.execute("set transaction read only");
            Faixa faixa = faixaColetada(h, chave);
            Estado estado = estado(h, chave);
            Map<StatusNsu, Long> porStatus = porStatus(h, chave);
            Map<Nsu, Vazios> vazios = vaziosDeBuracosAbertos(h, chave);
            List<BuracoAberto> buracos = new ArrayList<>();
            for (FaixaNsu f : JdbiNsuLedger.buracos(h, chave, SEM_TETO, limiteBuracos)) {
                buracos.add(comVazios(f, vazios));
            }
            List<Nsu> esgotados = vazios.entrySet().stream()
                    .filter(e -> e.getValue().quantidade() >= politica.maxVazios())
                    .map(Map.Entry::getKey)
                    .toList();
            Optional<Instant> ultimoOk = ultimoOk(h, chave);
            return new RelatorioNsu(chave, desde, faixa.menor(), faixa.maior(), estado.ultNsu(),
                    estado.bloqueadoAte(), porStatus, buracos, esgotados, recuperados(h, chave),
                    errosPorDesfecho(h, chave, desde), ultimoOk,
                    ultimoOk.map(t -> Duration.between(t, agora)));
        });
    }

    private static Query porChave(Handle h, String sql, ChaveColeta chave) {
        return h.createQuery(sql)
                .bind("fonte", chave.fonte().id())
                .bind("cnpj", chave.cnpj().valor())
                .bind("ambiente", chave.ambiente().name());
    }

    private static Faixa faixaColetada(Handle h, ChaveColeta chave) {
        return porChave(h, """
                select min(nsu) as menor, max(nsu) as maior from ledger_nsu
                where fonte = :fonte and cnpj_consultado = :cnpj and ambiente = :ambiente
                """, chave)
                .map((rs, ctx) -> new Faixa(nsu((Long) rs.getObject("menor")), nsu((Long) rs.getObject("maior"))))
                .one();
    }

    private static Estado estado(Handle h, ChaveColeta chave) {
        return porChave(h, """
                select ult_nsu, bloqueado_ate from estado_coleta
                where fonte = :fonte and cnpj_consultado = :cnpj and ambiente = :ambiente
                """, chave)
                .map((rs, ctx) -> new Estado(nsu((Long) rs.getObject("ult_nsu")),
                        Optional.ofNullable(rs.getTimestamp("bloqueado_ate")).map(Timestamp::toInstant)))
                .findOne()
                .orElse(new Estado(Optional.empty(), Optional.empty()));
    }

    private static Map<StatusNsu, Long> porStatus(Handle h, ChaveColeta chave) {
        Map<StatusNsu, Long> mapa = new EnumMap<>(StatusNsu.class);
        porChave(h, """
                select status, count(*) as qtd from ledger_nsu
                where fonte = :fonte and cnpj_consultado = :cnpj and ambiente = :ambiente
                group by status
                """, chave)
                .map((rs, ctx) -> Map.entry(StatusNsu.valueOf(rs.getString("status")), rs.getLong("qtd")))
                .forEach(e -> mapa.put(e.getKey(), e.getValue()));
        return mapa;
    }

    /** Vazios do consNSU por NSU que ainda não tem linha no ledger (buraco aberto), em ordem de NSU. */
    private static Map<Nsu, Vazios> vaziosDeBuracosAbertos(Handle h, ChaveColeta chave) {
        Map<Nsu, Vazios> mapa = new TreeMap<>();
        porChave(h, """
                select t.nsu_pedido, count(*) as qtd, max(t.iniciada_em) as ultimo
                from ledger_tentativa t
                where t.fonte = :fonte and t.cnpj_consultado = :cnpj and t.ambiente = :ambiente
                  and t.tipo = 'CONS_NSU' and t.desfecho = 'Vazio' and t.nsu_pedido is not null
                  and not exists (select 1 from ledger_nsu l
                                  where l.fonte = t.fonte and l.cnpj_consultado = t.cnpj_consultado
                                    and l.ambiente = t.ambiente and l.nsu = t.nsu_pedido)
                group by t.nsu_pedido
                """, chave)
                .map((rs, ctx) -> Map.entry(new Nsu(rs.getLong("nsu_pedido")),
                        new Vazios(rs.getInt("qtd"), rs.getTimestamp("ultimo").toInstant())))
                .forEach(e -> mapa.put(e.getKey(), e.getValue()));
        return mapa;
    }

    private static BuracoAberto comVazios(FaixaNsu faixa, Map<Nsu, Vazios> vazios) {
        int quantidade = 0;
        Instant ultimo = null;
        for (var e : vazios.entrySet()) {
            Nsu n = e.getKey();
            if (n.ehMenorQue(faixa.de()) || n.ehMaiorQue(faixa.ate())) {
                continue;
            }
            quantidade += e.getValue().quantidade();
            if (ultimo == null || e.getValue().ultimo().isAfter(ultimo)) {
                ultimo = e.getValue().ultimo();
            }
        }
        return new BuracoAberto(faixa, quantidade, Optional.ofNullable(ultimo));
    }

    private static List<Nsu> recuperados(Handle h, ChaveColeta chave) {
        return porChave(h, """
                select l.nsu from ledger_nsu l
                join ledger_tentativa t on t.id = l.tentativa_id
                where l.fonte = :fonte and l.cnpj_consultado = :cnpj and l.ambiente = :ambiente
                  and t.tipo = 'CONS_NSU'
                order by l.nsu
                """, chave)
                .map((rs, ctx) -> new Nsu(rs.getLong("nsu")))
                .list();
    }

    private static Map<String, Long> errosPorDesfecho(Handle h, ChaveColeta chave, Instant desde) {
        Map<String, Long> mapa = new TreeMap<>();
        porChave(h, """
                select desfecho, count(*) as qtd from ledger_tentativa
                where fonte = :fonte and cnpj_consultado = :cnpj and ambiente = :ambiente
                  and iniciada_em >= :desde and desfecho is not null and desfecho not in ('Ok', 'Vazio')
                group by desfecho
                """, chave)
                .bind("desde", Timestamp.from(desde))
                .map((rs, ctx) -> Map.entry(rs.getString("desfecho"), rs.getLong("qtd")))
                .forEach(e -> mapa.put(e.getKey(), e.getValue()));
        return mapa;
    }

    private static Optional<Instant> ultimoOk(Handle h, ChaveColeta chave) {
        return porChave(h, """
                select max(iniciada_em) from ledger_tentativa
                where fonte = :fonte and cnpj_consultado = :cnpj and ambiente = :ambiente and desfecho = 'Ok'
                """, chave)
                .map((rs, ctx) -> Optional.ofNullable(rs.getTimestamp(1)).map(Timestamp::toInstant))
                .one();
    }

    private static Optional<Nsu> nsu(Long valor) {
        return Optional.ofNullable(valor).map(Nsu::new);
    }
}
