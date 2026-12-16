package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.ledger.EntradaLedger;
import br.com.doc.ingest.domain.ledger.FaixaNsu;
import br.com.doc.ingest.domain.ledger.PoliticaRecuperacao;
import br.com.doc.ingest.domain.ledger.RelatorioNsu;
import br.com.doc.ingest.domain.ledger.RelatorioNsu.BuracoAberto;
import br.com.doc.ingest.domain.ledger.StatusNsu;
import br.com.doc.ingest.domain.ledger.Tentativa;
import br.com.doc.ingest.domain.ledger.TipoConsulta;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.model.Nsu;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** E3-S11: relatório de NSU por CNPJ consultado, lido de ledger_nsu + ledger_tentativa + estado_coleta. */
class RelatorioNsuTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final Instant AGORA = Instant.parse("2026-03-10T12:00:00Z");
    private static final Clock RELOGIO = Clock.fixed(AGORA, ZoneOffset.UTC);
    private static final FonteId FONTE = new FonteId("NFE_AN");
    private static final Cnpj CNPJ = new Cnpj("11222333000181");
    private static final ChaveColeta CHAVE = new ChaveColeta(FONTE, CNPJ, Ambiente.PRODUCAO);
    private static final ChaveColeta OUTRO_CNPJ =
            new ChaveColeta(FONTE, new Cnpj("99888777000100"), Ambiente.PRODUCAO);
    private static final ChaveColeta HOMOLOGACAO = new ChaveColeta(FONTE, CNPJ, Ambiente.HOMOLOGACAO);
    private static final PoliticaRecuperacao POLITICA = PoliticaRecuperacao.PADRAO.comLigada(true);
    private static final Instant DESDE = AGORA.minus(Duration.ofDays(1));

    private Jdbi jdbi;
    private JdbiRegistroTentativas tentativas;
    private JdbiRegistroRecuperacao recuperacao;
    private JdbiRelatorioNsu relatorio;

    @BeforeEach
    void prepara() {
        String schema = "relatorio_nsu_" + CONTADOR.incrementAndGet();
        Migracoes.aplicar(dataSourceNoSchema(schema));
        jdbi = Jdbi.create(dataSourceNoSchema(schema));
        tentativas = new JdbiRegistroTentativas(jdbi);
        recuperacao = new JdbiRegistroRecuperacao(jdbi, RELOGIO);
        // Leitura com o papel da aplicação (sem superuser).
        relatorio = new JdbiRelatorioNsu(Jdbi.create(dataSourceComoApp(schema)), RELOGIO, POLITICA, 2);
    }

    private void ledger(ChaveColeta chave, StatusNsu status, long... nsus) {
        var l = new JdbiNsuLedger(jdbi, chave.ambiente(), RELOGIO);
        for (long n : nsus) {
            l.registrar(chave.fonte(), chave.cnpj(), new EntradaLedger(new Nsu(n), status,
                    Optional.of(new BlobRef("raw/pull/segredo-" + n + ".xml", "a".repeat(64))),
                    Optional.of("procNFe_v4.00.xsd")));
        }
    }

    private void ledger(long... nsus) {
        ledger(CHAVE, StatusNsu.BAIXADO, nsus);
    }

    private void estado(ChaveColeta chave, long ultNsu, Instant bloqueadoAte) {
        jdbi.useHandle(h -> h.createUpdate("""
                        insert into estado_coleta (fonte, cnpj_consultado, ambiente, cursor_token, ult_nsu, bloqueado_ate)
                        values (:fonte, :cnpj, :ambiente, :cursor, :ult, :bloq)""")
                .bind("fonte", chave.fonte().id())
                .bind("cnpj", chave.cnpj().valor())
                .bind("ambiente", chave.ambiente().name())
                .bind("cursor", String.valueOf(ultNsu))
                .bind("ult", ultNsu)
                .bind("bloq", bloqueadoAte == null ? null : Timestamp.from(bloqueadoAte))
                .execute());
    }

    private static Tentativa tentativa(ChaveColeta chave, TipoConsulta tipo, Instant em, Long nsu, String desfecho) {
        return new Tentativa(chave, tipo, em, Optional.empty(), Optional.empty(),
                Optional.ofNullable(nsu).map(Nsu::new), desfecho, 0, 10, "worker-1");
    }

    private void vazio(long nsu, Instant em) {
        tentativas.registrar(tentativa(CHAVE, TipoConsulta.CONS_NSU, em, nsu, "Vazio"));
    }

    private static FaixaNsu f(long de, long ate) {
        return new FaixaNsu(new Nsu(de), new Nsu(ate));
    }

    @Test
    void faixaColetadaEUltNsuDoCursor() {
        ledger(3, 9, 15);
        ledger(OUTRO_CNPJ, StatusNsu.BAIXADO, 1, 100);
        ledger(HOMOLOGACAO, StatusNsu.BAIXADO, 50);
        Instant bloqueio = AGORA.plus(Duration.ofMinutes(40));
        estado(CHAVE, 15, bloqueio);
        estado(OUTRO_CNPJ, 100, null);

        RelatorioNsu r = relatorio.gerar(CHAVE, DESDE);

        assertThat(r.chave()).isEqualTo(CHAVE);
        assertThat(r.desde()).isEqualTo(DESDE);
        assertThat(r.menorNsu()).contains(new Nsu(3));
        assertThat(r.maiorNsu()).contains(new Nsu(15));
        assertThat(r.ultNsuCursor()).contains(new Nsu(15));
        assertThat(r.bloqueadoAte()).contains(bloqueio);
    }

    @Test
    void ledgerVazioESemEstado() {
        RelatorioNsu r = relatorio.gerar(CHAVE, DESDE);

        assertThat(r.menorNsu()).isEmpty();
        assertThat(r.maiorNsu()).isEmpty();
        assertThat(r.ultNsuCursor()).isEmpty();
        assertThat(r.bloqueadoAte()).isEmpty();
        assertThat(r.porStatus()).isEmpty();
        assertThat(r.buracosAbertos()).isEmpty();
        assertThat(r.esgotados()).isEmpty();
        assertThat(r.recuperados()).isEmpty();
        assertThat(r.tentativasComErro()).isEmpty();
        assertThat(r.ultimoSucesso()).isEmpty();
        assertThat(r.idadeUltimoSucesso()).isEmpty();
    }

    @Test
    void contagemPorStatus() {
        ledger(CHAVE, StatusNsu.BAIXADO, 1, 2, 3);
        ledger(CHAVE, StatusNsu.RESUMO, 4);
        ledger(CHAVE, StatusNsu.EVENTO, 5, 6);
        ledger(OUTRO_CNPJ, StatusNsu.DESCARTADO, 1);

        assertThat(relatorio.gerar(CHAVE, DESDE).porStatus()).containsOnly(
                Map.entry(StatusNsu.BAIXADO, 3L),
                Map.entry(StatusNsu.RESUMO, 1L),
                Map.entry(StatusNsu.EVENTO, 2L));
    }

    @Test
    void buracosAbertosEmFaixasComTentativas() {
        ledger(1, 5, 7, 20, 30);
        Instant v1 = AGORA.minus(Duration.ofDays(3));
        Instant v2 = AGORA.minus(Duration.ofDays(2));
        vazio(3, v1);
        vazio(2, v2);
        vazio(6, v1);
        // outro CNPJ não conta
        tentativas.registrar(tentativa(OUTRO_CNPJ, TipoConsulta.CONS_NSU, AGORA, 3L, "Vazio"));

        // limite de 2 faixas (construtor do relatório)
        assertThat(relatorio.gerar(CHAVE, DESDE).buracosAbertos()).containsExactly(
                new BuracoAberto(f(2, 4), 2, Optional.of(v2)),
                new BuracoAberto(f(6, 6), 1, Optional.of(v1)));

        var semLimite = new JdbiRelatorioNsu(jdbi, RELOGIO, POLITICA, 10);
        assertThat(semLimite.gerar(CHAVE, DESDE).buracosAbertos()).containsExactly(
                new BuracoAberto(f(2, 4), 2, Optional.of(v2)),
                new BuracoAberto(f(6, 6), 1, Optional.of(v1)),
                new BuracoAberto(f(8, 19), 0, Optional.empty()),
                new BuracoAberto(f(21, 29), 0, Optional.empty()));
    }

    @Test
    void buracosEsgotados() {
        ledger(1, 10);
        for (int i = 0; i < 3; i++) {
            vazio(4, AGORA.minus(Duration.ofDays(5 - i)));
        }
        vazio(6, AGORA.minus(Duration.ofDays(2)));
        vazio(6, AGORA.minus(Duration.ofDays(1)));
        // NSU 8 esgotou mas depois apareceu no ledger: não é mais buraco
        for (int i = 0; i < 3; i++) {
            vazio(8, AGORA.minus(Duration.ofDays(5 - i)));
        }
        ledger(8);

        RelatorioNsu r = relatorio.gerar(CHAVE, DESDE);

        assertThat(r.esgotados()).containsExactly(new Nsu(4));
    }

    @Test
    void recuperadosSaoOsComTentativaConsNsu() {
        ledger(1, 10);
        recuperacao.registrar(tentativa(CHAVE, TipoConsulta.CONS_NSU, AGORA, 7L, "Ok"),
                Optional.of(new EntradaLedger(new Nsu(7), StatusNsu.BAIXADO)), Optional.empty());
        recuperacao.registrar(tentativa(CHAVE, TipoConsulta.CONS_NSU, AGORA, 3L, "Ok"),
                Optional.of(new EntradaLedger(new Nsu(3), StatusNsu.RESUMO)), Optional.empty());
        // tentativa sem entrada (Vazio) não é recuperado
        recuperacao.registrar(tentativa(CHAVE, TipoConsulta.CONS_NSU, AGORA, 5L, "Vazio"),
                Optional.empty(), Optional.empty());
        // linha ligada a uma tentativa de distribuição não é recuperada
        recuperacao.registrar(tentativa(CHAVE, TipoConsulta.DISTRIBUICAO, AGORA, null, "Ok"),
                Optional.of(new EntradaLedger(new Nsu(11), StatusNsu.BAIXADO)), Optional.empty());
        // outro CNPJ
        recuperacao.registrar(tentativa(OUTRO_CNPJ, TipoConsulta.CONS_NSU, AGORA, 4L, "Ok"),
                Optional.of(new EntradaLedger(new Nsu(4), StatusNsu.BAIXADO)), Optional.empty());

        assertThat(relatorio.gerar(CHAVE, DESDE).recuperados()).containsExactly(new Nsu(3), new Nsu(7));
    }

    @Test
    void tentativasComErroPorDesfechoNaJanela() {
        Instant dentro = AGORA.minus(Duration.ofHours(2));
        Instant fora = DESDE.minusSeconds(1);
        tentativas.registrar(tentativa(CHAVE, TipoConsulta.DISTRIBUICAO, dentro, null, "IndisponivelTemporario"));
        tentativas.registrar(tentativa(CHAVE, TipoConsulta.CONS_NSU, dentro, 4L, "IndisponivelTemporario"));
        tentativas.registrar(tentativa(CHAVE, TipoConsulta.CONS_NSU, dentro, 5L, "LimiteAtingido"));
        tentativas.registrar(tentativa(CHAVE, TipoConsulta.DISTRIBUICAO, DESDE, null, "ServicoFora"));
        tentativas.registrar(tentativa(CHAVE, TipoConsulta.DISTRIBUICAO, fora, null, "ErroAutenticacao"));
        tentativas.registrar(tentativa(CHAVE, TipoConsulta.DISTRIBUICAO, dentro, null, "Ok"));
        tentativas.registrar(tentativa(CHAVE, TipoConsulta.DISTRIBUICAO, dentro, null, "Vazio"));
        tentativas.registrar(tentativa(OUTRO_CNPJ, TipoConsulta.DISTRIBUICAO, dentro, null, "ServicoFora"));
        tentativas.registrar(tentativa(HOMOLOGACAO, TipoConsulta.DISTRIBUICAO, dentro, null, "ServicoFora"));

        assertThat(relatorio.gerar(CHAVE, DESDE).tentativasComErro()).containsOnly(
                Map.entry("IndisponivelTemporario", 2L),
                Map.entry("LimiteAtingido", 1L),
                Map.entry("ServicoFora", 1L));
    }

    @Test
    void ultimoSucessoEIdadeEm() {
        Instant ok1 = AGORA.minus(Duration.ofHours(5));
        Instant ok2 = AGORA.minus(Duration.ofMinutes(90));
        tentativas.registrar(tentativa(CHAVE, TipoConsulta.DISTRIBUICAO, ok1, null, "Ok"));
        tentativas.registrar(tentativa(CHAVE, TipoConsulta.DISTRIBUICAO, ok2, null, "Ok"));
        tentativas.registrar(tentativa(CHAVE, TipoConsulta.DISTRIBUICAO, AGORA.minusSeconds(60), null, "Vazio"));
        tentativas.registrar(tentativa(CHAVE, TipoConsulta.DISTRIBUICAO, AGORA.minusSeconds(30), null, "ServicoFora"));
        tentativas.registrar(tentativa(OUTRO_CNPJ, TipoConsulta.DISTRIBUICAO, AGORA, null, "Ok"));

        RelatorioNsu r = relatorio.gerar(CHAVE, DESDE);

        assertThat(r.ultimoSucesso()).contains(ok2);
        assertThat(r.idadeUltimoSucesso()).contains(Duration.ofMinutes(90));
    }

    @Test
    void naoTemBlobRefNemChaveNemXml() {
        ledger(1, 5);
        recuperacao.registrar(tentativa(CHAVE, TipoConsulta.CONS_NSU, AGORA, 3L, "Ok"),
                Optional.of(new EntradaLedger(new Nsu(3), StatusNsu.BAIXADO,
                        Optional.of(new BlobRef("raw/pull/segredo-3.xml", "b".repeat(64))),
                        Optional.of("procNFe_v4.00.xsd"))), Optional.empty());
        estado(CHAVE, 5, null);

        RelatorioNsu r = relatorio.gerar(CHAVE, DESDE);

        assertThat(r.toString())
                .doesNotContain("segredo", "a".repeat(64), "b".repeat(64), "procNFe", "<", "raw/");
        assertThat(Arrays.stream(RelatorioNsu.class.getRecordComponents()).map(RecordComponent::getGenericType)
                .map(Object::toString))
                .noneMatch(t -> t.contains("BlobRef") || t.contains("ChaveAcesso") || t.contains("byte"));
        assertThat(Arrays.stream(RelatorioNsu.class.getRecordComponents()).map(RecordComponent::getName))
                .noneMatch(n -> n.toLowerCase().contains("blob") || n.toLowerCase().contains("xml")
                        || n.toLowerCase().contains("chaveacesso"));
    }
}
