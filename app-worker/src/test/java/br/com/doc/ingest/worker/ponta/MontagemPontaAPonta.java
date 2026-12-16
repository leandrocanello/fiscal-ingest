package br.com.doc.ingest.worker.ponta;

import br.com.doc.ingest.adapter.fake.FakeSourceAdapter;
import br.com.doc.ingest.adapter.nfe.doczip.ParserDfeNfe;
import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.catalogo.Catalogo;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.coleta.ColetaReivindicada;
import br.com.doc.ingest.domain.coleta.EstadoColetaRepositorio;
import br.com.doc.ingest.domain.coleta.PedidoReivindicacao;
import br.com.doc.ingest.domain.ledger.PoliticaRecuperacao;
import br.com.doc.ingest.domain.ledger.RegistroRecuperacao;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.usecase.RecuperarGapUseCase;
import br.com.doc.ingest.infra.postgres.JdbiCadastroEmpresas;
import br.com.doc.ingest.infra.postgres.JdbiCatalogo;
import br.com.doc.ingest.infra.postgres.JdbiEstadoColeta;
import br.com.doc.ingest.infra.postgres.JdbiFilaColeta;
import br.com.doc.ingest.infra.postgres.JdbiNsuLedger;
import br.com.doc.ingest.infra.postgres.JdbiQuarentena;
import br.com.doc.ingest.infra.postgres.JdbiRegistroRecuperacao;
import br.com.doc.ingest.infra.postgres.JdbiRegistroTentativas;
import br.com.doc.ingest.infra.postgres.Migracoes;
import br.com.doc.ingest.infra.postgres.PostgresTestBase;
import br.com.doc.ingest.infra.postgres.RelayOutbox;
import br.com.doc.ingest.infra.postgres.UsuarioAppCatalogo;
import br.com.doc.ingest.worker.coleta.CodecDocsColetados;
import br.com.doc.ingest.worker.coleta.ColetorDeCnpj;
import br.com.doc.ingest.worker.coleta.ConsumidorDocsColetados;
import br.com.doc.ingest.worker.coleta.PoliticaColeta;
import br.com.doc.ingest.worker.coleta.ResultadoColeta;
import br.com.doc.ingest.worker.processador.ProcessadorColetado;
import org.jdbi.v3.core.Jdbi;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;

/**
 * Composição de teste do ponta a ponta (a de produção ainda não existe, DA-32): Postgres real, catálogo como
 * usuário sem superuser, relay do outbox ligado ao consumidor de {@code docs.coletados}.
 */
final class MontagemPontaAPonta {

    static final FonteId FONTE = new FonteId("NFE_AN");
    static final Ambiente AMBIENTE = Ambiente.PRODUCAO;
    static final Instant INICIO = Instant.parse("2026-11-13T12:00:00Z");
    static final PoliticaColeta POLITICA = new PoliticaColeta(
            Duration.ofMinutes(1), Duration.ofHours(1), Duration.ofMinutes(5), 10, Duration.ofMinutes(1));

    private static final AtomicInteger CONTADOR = new AtomicInteger();

    /** Relógio que anda só quando o teste manda. */
    static final class RelogioManual extends Clock {
        private volatile Instant agora;

        RelogioManual(Instant inicio) {
            this.agora = inicio;
        }

        void avancar(Duration d) {
            agora = agora.plus(d);
        }

        @Override public ZoneId getZone() { return ZoneId.of("UTC"); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return agora; }
    }

    final Jdbi admin;
    final RelogioManual clock = new RelogioManual(INICIO);
    final BlobStore blobs;
    final FakeSourceAdapter fake;
    final JdbiFilaColeta fila;
    final JdbiEstadoColeta estado;
    final Catalogo catalogo;
    final ColetorDeCnpj coletor;
    final RelayOutbox relay;
    final ConsumidorDocsColetados consumidor;

    MontagemPontaAPonta(BlobStore blobs) {
        this(blobs, null);
    }

    /** @param decoradorEstado permite o teste de caos interpor falhas no repositório de estado. */
    MontagemPontaAPonta(BlobStore blobs, UnaryOperator<EstadoColetaRepositorio> decoradorEstado) {
        this(blobs, decoradorEstado, PoliticaRecuperacao.PADRAO, null);
    }

    /**
     * @param recuperacao          política da recuperação de buracos (E3-S11); ligada, o coletor faz consNSU
     *                             antes da distribuição
     * @param decoradorRecuperacao permite o teste de caos interpor falhas no registro da recuperação
     */
    MontagemPontaAPonta(BlobStore blobs, UnaryOperator<EstadoColetaRepositorio> decoradorEstado,
                        PoliticaRecuperacao recuperacao, UnaryOperator<RegistroRecuperacao> decoradorRecuperacao) {
        this.blobs = blobs;
        String schema = "ponta_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = PostgresTestBase.dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        UsuarioAppCatalogo.ligarRlsDeEmpresa(admin, schema);
        Jdbi app = UsuarioAppCatalogo.jdbi(admin, schema);

        fake = new FakeSourceAdapter(FONTE, blobs, 10);
        fake.modoEstrito(true);
        fake.usarRelogio(clock);
        fila = new JdbiFilaColeta(admin, clock);
        estado = new JdbiEstadoColeta(admin, clock);
        catalogo = new JdbiCatalogo(app, clock);
        var codec = new CodecDocsColetados();
        var repositorio = decoradorEstado == null ? estado : decoradorEstado.apply(estado);
        var tentativas = new JdbiRegistroTentativas(admin);
        var ledger = new JdbiNsuLedger(admin, AMBIENTE, clock);
        RegistroRecuperacao registro = new JdbiRegistroRecuperacao(admin, clock);
        if (decoradorRecuperacao != null) {
            registro = decoradorRecuperacao.apply(registro);
        }
        var recuperar = new RecuperarGapUseCase(ledger, fake, tentativas, registro, codec, clock, recuperacao);
        coletor = new ColetorDeCnpj(fake, repositorio, fila, codec, tentativas, clock,
                new PoliticaColeta(POLITICA.pausaPadrao(), POLITICA.janelaVazio(), POLITICA.lease(),
                        POLITICA.maxPaginas(), POLITICA.pausaFalha(), recuperacao),
                recuperar);
        var processador = new ProcessadorColetado(blobs, new ParserDfeNfe(), catalogo,
                new JdbiCadastroEmpresas(app), new JdbiQuarentena(app, clock));
        consumidor = new ConsumidorDocsColetados(codec, ledger, processador);
        relay = new RelayOutbox(admin, clock, consumidor, 100);
    }

    void cadastrarColeta(Cnpj cnpj) {
        estado.criarSeAusente(new ChaveColeta(FONTE, cnpj, AMBIENTE));
    }

    /** Um ciclo: reivindica tudo que está vencido e coleta cada CNPJ. */
    List<ResultadoColeta> ciclo() {
        List<ColetaReivindicada> reivindicadas = fila.reivindicar(
                new PedidoReivindicacao("worker-1", POLITICA.lease(), 50));
        List<ResultadoColeta> resultados = new ArrayList<>();
        reivindicadas.forEach(r -> resultados.add(coletor.coletar(r)));
        return resultados;
    }

    long tenant() {
        return admin.withHandle(h -> h.createUpdate("insert into tenant (nome) values ('t')")
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    long empresa(long tenantId, Cnpj cnpj, String tipo) {
        return admin.withHandle(h -> h.createUpdate("insert into empresa "
                        + "(tenant_id, cnpj, raiz_cnpj, razao_social, tipo, ambiente, ativo) "
                        + "values (:t, :c, :r, 'Empresa Sintetica', :tipo, 'PRODUCAO', true)")
                .bind("t", tenantId).bind("c", cnpj.valor()).bind("r", cnpj.valor().substring(0, 8))
                .bind("tipo", tipo)
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    long escalar(String sql) {
        return admin.withHandle(h -> h.createQuery(sql).mapTo(Long.class).one());
    }

    long contar(String tabela) {
        return admin.withHandle(h -> h.createQuery("select count(*) from " + tabela).mapTo(Long.class).one());
    }
}
