package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.ledger.RegistroTentativas;
import br.com.doc.ingest.domain.ledger.Tentativa;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Nsu;
import org.jdbi.v3.core.Jdbi;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@link RegistroTentativas} em Postgres ({@code ledger_tentativa}, append-only pela V2).
 * Grava só o nome do desfecho; {@code cstat_bruto} fica sempre nulo (inv. 4).
 */
public final class JdbiRegistroTentativas implements RegistroTentativas {

    private final Jdbi jdbi;

    public JdbiRegistroTentativas(Jdbi jdbi) {
        this.jdbi = jdbi;
    }

    @Override
    public long registrar(Tentativa tentativa) {
        return jdbi.withHandle(h -> TentativaSql.inserir(h, tentativa));
    }

    @Override
    public int pontuaisDesde(ChaveColeta chave, Instant desde) {
        return jdbi.withHandle(h -> h.createQuery("""
                        select count(*) from ledger_tentativa
                        where fonte = :fonte and cnpj_consultado = :cnpj and ambiente = :ambiente
                          and tipo in ('CONS_NSU', 'CONS_CHAVE') and iniciada_em >= :desde
                        """)
                .bind("fonte", chave.fonte().id())
                .bind("cnpj", chave.cnpj().valor())
                .bind("ambiente", chave.ambiente().name())
                .bind("desde", Timestamp.from(desde))
                .mapTo(Integer.class)
                .one());
    }

    @Override
    public int pontuaisGlobaisDesde(Ambiente ambiente, Instant desde) {
        return jdbi.withHandle(h -> h.createQuery("""
                        select count(*) from ledger_tentativa
                        where ambiente = :ambiente and tipo in ('CONS_NSU', 'CONS_CHAVE')
                          and iniciada_em >= :desde
                        """)
                .bind("ambiente", ambiente.name())
                .bind("desde", Timestamp.from(desde))
                .mapTo(Integer.class)
                .one());
    }

    @Override
    public Map<Nsu, List<Instant>> vaziosPorNsu(ChaveColeta chave) {
        Map<Nsu, List<Instant>> vazios = new LinkedHashMap<>();
        jdbi.useHandle(h -> h.createQuery("""
                        select nsu_pedido, iniciada_em from ledger_tentativa
                        where fonte = :fonte and cnpj_consultado = :cnpj and ambiente = :ambiente
                          and tipo = 'CONS_NSU' and desfecho = 'Vazio' and nsu_pedido is not null
                        order by nsu_pedido, iniciada_em, id
                        """)
                .bind("fonte", chave.fonte().id())
                .bind("cnpj", chave.cnpj().valor())
                .bind("ambiente", chave.ambiente().name())
                .map((rs, ctx) -> Map.entry(new Nsu(rs.getLong(1)), rs.getTimestamp(2).toInstant()))
                .forEach(e -> vazios.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue())));
        Map<Nsu, List<Instant>> imutavel = new LinkedHashMap<>();
        vazios.forEach((nsu, instantes) -> imutavel.put(nsu, List.copyOf(instantes)));
        return Collections.unmodifiableMap(imutavel);
    }
}
