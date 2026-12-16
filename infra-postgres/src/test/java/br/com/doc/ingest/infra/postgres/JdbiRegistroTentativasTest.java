package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.adapter.Desfecho;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.ledger.Tentativa;
import br.com.doc.ingest.domain.ledger.TipoConsulta;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.model.Nsu;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** E3-S11: trilha de consultas no {@code ledger_tentativa} e orçamento persistente dos pontuais (D2). */
class JdbiRegistroTentativasTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final Instant T0 = Instant.parse("2026-03-01T10:00:00Z");
    private static final FonteId FONTE = new FonteId("NFE_AN");
    private static final ChaveColeta CHAVE = new ChaveColeta(FONTE, new Cnpj("11222333000181"), Ambiente.PRODUCAO);
    private static final ChaveColeta OUTRO_CNPJ =
            new ChaveColeta(FONTE, new Cnpj("99888777000100"), Ambiente.PRODUCAO);
    private static final ChaveColeta HOMOLOGACAO =
            new ChaveColeta(FONTE, new Cnpj("11222333000181"), Ambiente.HOMOLOGACAO);

    private Jdbi jdbi;
    private JdbiRegistroTentativas registro;

    @BeforeEach
    void prepara() {
        String schema = "tentativas_" + CONTADOR.incrementAndGet();
        Migracoes.aplicar(dataSourceNoSchema(schema));
        jdbi = Jdbi.create(dataSourceNoSchema(schema));
        // Asserts com o papel da aplicação: as colunas novas precisam de insert/select para o fiscal_app.
        registro = new JdbiRegistroTentativas(Jdbi.create(dataSourceComoApp(schema)));
    }

    private static Tentativa distribuicao(Instant em, String in, String out, Desfecho d, int docs) {
        return new Tentativa(CHAVE, TipoConsulta.DISTRIBUICAO, em, Optional.of(in), Optional.of(out),
                Optional.empty(), Tentativa.nomeDe(d), docs, 120, "worker-1");
    }

    private static Tentativa consNsu(ChaveColeta chave, Instant em, long nsu, Desfecho d) {
        return new Tentativa(chave, TipoConsulta.CONS_NSU, em, Optional.empty(), Optional.empty(),
                Optional.of(new Nsu(nsu)), Tentativa.nomeDe(d), d instanceof Desfecho.Ok ? 1 : 0, 80, "worker-1");
    }

    private static Tentativa consChave(ChaveColeta chave, Instant em) {
        return new Tentativa(chave, TipoConsulta.CONS_CHAVE, em, Optional.empty(), Optional.empty(),
                Optional.empty(), "Ok", 1, 80, "worker-1");
    }

    private record Linha(String fonte, String cnpj, String ambiente, String tipo, Instant iniciadaEm,
                         String cursorIn, String cursorOut, Long nsuPedido, String desfecho, String cstat,
                         Integer qtdDocs, Long duracaoMs, String workerId) {
    }

    private Linha linha(long id) {
        return jdbi.withHandle(h -> h.createQuery("""
                        select fonte, cnpj_consultado, ambiente, tipo, iniciada_em, cursor_in, cursor_out,
                               nsu_pedido, desfecho, cstat_bruto, qtd_docs, duracao_ms, worker_id
                        from ledger_tentativa where id = :id""")
                .bind("id", id)
                .map((rs, c) -> new Linha(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getTimestamp(5).toInstant(), rs.getString(6), rs.getString(7),
                        (Long) rs.getObject(8), rs.getString(9), rs.getString(10),
                        (Integer) rs.getObject(11), (Long) rs.getObject(12), rs.getString(13)))
                .one());
    }

    @Test
    void registraDistribuicaoComCursoresEDesfecho() {
        long id = registro.registrar(distribuicao(T0, "10", "15", new Desfecho.Ok(), 5));

        assertThat(linha(id)).isEqualTo(new Linha("NFE_AN", "11222333000181", "PRODUCAO", "DISTRIBUICAO", T0,
                "10", "15", null, "Ok", null, 5, 120L, "worker-1"));
    }

    @Test
    void registraPontualComNsuPedido() {
        long id = registro.registrar(consNsu(CHAVE, T0, 42, new Desfecho.Ok()));

        Linha l = linha(id);
        assertThat(l.tipo()).isEqualTo("CONS_NSU");
        assertThat(l.nsuPedido()).isEqualTo(42L);
        assertThat(l.cursorIn()).isNull();
        assertThat(l.cursorOut()).isNull();
    }

    @Test
    void gravaNomeDoDesfechoECstatNulo() {
        long id = registro.registrar(distribuicao(T0, "1", "1",
                new Desfecho.IndisponivelDefinitivo("cStat 589: NSU maior que o máximo"), 0));
        long idLimite = registro.registrar(consNsu(CHAVE, T0, 7, new Desfecho.LimiteAtingido(Duration.ofHours(1))));

        assertThat(linha(id).desfecho()).isEqualTo("IndisponivelDefinitivo");
        assertThat(linha(id).cstat()).isNull();
        assertThat(linha(idLimite).desfecho()).isEqualTo("LimiteAtingido");
        assertThat(linha(idLimite).cstat()).isNull();
    }

    @Test
    void contaPontuaisDoCnpjNaJanela() {
        registro.registrar(consNsu(CHAVE, T0.minus(Duration.ofMinutes(61)), 1, new Desfecho.Ok()));
        registro.registrar(consNsu(CHAVE, T0.minus(Duration.ofMinutes(60)), 2, new Desfecho.Ok()));
        registro.registrar(consNsu(CHAVE, T0.minus(Duration.ofMinutes(5)), 3, new Desfecho.Vazio()));
        registro.registrar(distribuicao(T0.minus(Duration.ofMinutes(4)), "1", "2", new Desfecho.Ok(), 1));
        registro.registrar(consNsu(OUTRO_CNPJ, T0.minus(Duration.ofMinutes(3)), 4, new Desfecho.Ok()));
        registro.registrar(consNsu(HOMOLOGACAO, T0.minus(Duration.ofMinutes(2)), 5, new Desfecho.Ok()));

        assertThat(registro.pontuaisDesde(CHAVE, T0.minus(Duration.ofHours(1)))).isEqualTo(2);
        assertThat(registro.pontuaisDesde(OUTRO_CNPJ, T0.minus(Duration.ofHours(1)))).isEqualTo(1);
    }

    @Test
    void contaPontuaisGlobaisDoAmbienteNaJanela() {
        registro.registrar(consNsu(CHAVE, T0.minus(Duration.ofMinutes(90)), 1, new Desfecho.Ok()));
        registro.registrar(consNsu(CHAVE, T0.minus(Duration.ofMinutes(10)), 2, new Desfecho.Ok()));
        registro.registrar(consChave(OUTRO_CNPJ, T0.minus(Duration.ofMinutes(9))));
        registro.registrar(consNsu(HOMOLOGACAO, T0.minus(Duration.ofMinutes(8)), 3, new Desfecho.Ok()));
        registro.registrar(distribuicao(T0.minus(Duration.ofMinutes(7)), "1", "2", new Desfecho.Ok(), 1));

        assertThat(registro.pontuaisGlobaisDesde(Ambiente.PRODUCAO, T0.minus(Duration.ofHours(1)))).isEqualTo(2);
        assertThat(registro.pontuaisGlobaisDesde(Ambiente.HOMOLOGACAO, T0.minus(Duration.ofHours(1)))).isEqualTo(1);
    }

    @Test
    void consNsuEConsChaveSomamNoMesmoOrcamento() {
        registro.registrar(consNsu(CHAVE, T0, 1, new Desfecho.Ok()));
        registro.registrar(consChave(CHAVE, T0.plusSeconds(1)));
        registro.registrar(consChave(CHAVE, T0.plusSeconds(2)));

        assertThat(registro.pontuaisDesde(CHAVE, T0)).isEqualTo(3);
        assertThat(registro.pontuaisGlobaisDesde(Ambiente.PRODUCAO, T0)).isEqualTo(3);
    }

    @Test
    void tentativasVaziasPorNsu() {
        Instant d1 = T0.minus(Duration.ofDays(2));
        Instant d2 = T0.minus(Duration.ofDays(1));
        registro.registrar(consNsu(CHAVE, d2, 7, new Desfecho.Vazio()));
        registro.registrar(consNsu(CHAVE, d1, 7, new Desfecho.Vazio()));
        registro.registrar(consNsu(CHAVE, T0, 8, new Desfecho.Vazio()));
        registro.registrar(consNsu(CHAVE, T0, 9, new Desfecho.Ok()));
        registro.registrar(consNsu(CHAVE, T0, 10, new Desfecho.IndisponivelTemporario(Duration.ofMinutes(5))));
        registro.registrar(consNsu(OUTRO_CNPJ, T0, 7, new Desfecho.Vazio()));
        registro.registrar(consNsu(HOMOLOGACAO, T0, 7, new Desfecho.Vazio()));

        Map<Nsu, List<Instant>> vazios = registro.vaziosPorNsu(CHAVE);

        assertThat(vazios).containsOnly(
                Map.entry(new Nsu(7), List.of(d1, d2)),
                Map.entry(new Nsu(8), List.of(T0)));
    }

    @Test
    void semTentativasNaoHaVazios() {
        assertThat(registro.vaziosPorNsu(CHAVE)).isEmpty();
        assertThat(registro.pontuaisDesde(CHAVE, T0)).isZero();
    }
}
