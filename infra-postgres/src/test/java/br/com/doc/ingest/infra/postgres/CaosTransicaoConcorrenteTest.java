package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.adapter.Cursor;
import br.com.doc.ingest.domain.coleta.Ator;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.coleta.ConfirmacaoLote;
import br.com.doc.ingest.domain.coleta.EstadoColeta;
import br.com.doc.ingest.domain.coleta.PosicaoColeta;
import br.com.doc.ingest.domain.coleta.ResultadoCas;
import br.com.doc.ingest.domain.coleta.ResultadoTransicao;
import br.com.doc.ingest.domain.ledger.EntradaLedger;
import br.com.doc.ingest.domain.ledger.StatusNsu;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.model.Nsu;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Caos (§15 item 7): transições concorrentes no mesmo {@code estado_coleta}. O
 * {@code update ... where estado = :de} dá um só vencedor e nunca pisa no cursor (inv. 1).
 */
class CaosTransicaoConcorrenteTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final Instant AGORA = Instant.parse("2026-11-10T12:00:00Z");
    private static final ChaveColeta CHAVE =
            new ChaveColeta(new FonteId("NFE_AN"), new Cnpj("11222333000181"), Ambiente.PRODUCAO);

    private Jdbi admin;
    private JdbiEstadoColeta estados;
    private JdbiTransicoesColeta transicoes;

    @BeforeEach
    void prepara() {
        String schema = "caos_transicao_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        var relogio = new RelogioManual(AGORA);
        Jdbi app = UsuarioAppCatalogo.jdbi(admin, schema);
        estados = new JdbiEstadoColeta(app, relogio);
        estados.criarSeAusente(CHAVE);
        transicoes = new JdbiTransicoesColeta(app, relogio);
    }

    @RepeatedTest(30)
    void duasTransicoesDoMesmoEstadoTemUmVencedor() throws Exception {
        var resultados = concorrer(List.of(
                () -> transicoes.transicionar(CHAVE, EstadoColeta.ATIVO, EstadoColeta.CERT_VENCIDO, "vencido", Ator.SISTEMA),
                () -> transicoes.transicionar(CHAVE, EstadoColeta.ATIVO, EstadoColeta.CONSENTIMENTO_REVOGADO, "revogado", Ator.SISTEMA)));

        assertThat(resultados.stream().filter(ResultadoTransicao.Aplicada.class::isInstance)).hasSize(1);
        assertThat(resultados.stream().filter(ResultadoTransicao.Conflito.class::isInstance)).hasSize(1);
        assertThat(linhasDeAuditoria()).isEqualTo(1);
    }

    @RepeatedTest(30)
    void transicaoEConfirmarLoteAoMesmoTempoNaoPerdemCursor() throws Exception {
        var lida = estados.carregar(CHAVE).orElseThrow();
        var lote = new ConfirmacaoLote(lida, new Cursor("5"), new Nsu(5),
                List.of(new EntradaLedger(new Nsu(1), StatusNsu.RESUMO), new EntradaLedger(new Nsu(2), StatusNsu.RESUMO),
                        new EntradaLedger(new Nsu(3), StatusNsu.RESUMO), new EntradaLedger(new Nsu(4), StatusNsu.RESUMO),
                        new EntradaLedger(new Nsu(5), StatusNsu.RESUMO)));

        var resultados = concorrer(List.of(
                () -> transicoes.transicionar(CHAVE, EstadoColeta.ATIVO, EstadoColeta.CERT_VENCIDO, "vencido", Ator.SISTEMA),
                () -> estados.confirmarLote(lote)));

        assertThat(resultados).contains(new ResultadoCas.Aplicado(1));
        assertThat(resultados).contains(new ResultadoTransicao.Aplicada(EstadoColeta.ATIVO, EstadoColeta.CERT_VENCIDO));
        assertThat(estados.carregar(CHAVE)).contains(new PosicaoColeta(CHAVE, new Cursor("5"), new Nsu(5), 1));
        String estado = admin.withHandle(h -> h.createQuery("select estado from estado_coleta").mapTo(String.class).one());
        assertThat(estado).isEqualTo("CERT_VENCIDO");
        assertThat(linhasDeAuditoria()).isEqualTo(1);
    }

    private long linhasDeAuditoria() {
        return admin.withHandle(h -> h.createQuery("select count(*) from estado_coleta_transicao").mapTo(Long.class).one());
    }

    private List<Object> concorrer(List<Callable<Object>> tarefas) throws Exception {
        var barreira = new CyclicBarrier(tarefas.size());
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var futuros = tarefas.stream().map(t -> executor.submit(() -> {
                barreira.await(10, TimeUnit.SECONDS);
                return t.call();
            })).toList();
            var resultados = new java.util.ArrayList<Object>();
            for (var f : futuros) {
                resultados.add(f.get(30, TimeUnit.SECONDS));
            }
            return resultados;
        }
    }
}
