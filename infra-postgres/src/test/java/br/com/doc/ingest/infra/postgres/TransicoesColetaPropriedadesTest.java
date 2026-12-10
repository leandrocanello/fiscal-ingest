package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.adapter.Cursor;
import br.com.doc.ingest.domain.coleta.Ator;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.coleta.ConfirmacaoLote;
import br.com.doc.ingest.domain.coleta.EstadoColeta;
import br.com.doc.ingest.domain.coleta.MaquinaEstadosColeta;
import br.com.doc.ingest.domain.coleta.ResultadoCas;
import br.com.doc.ingest.domain.coleta.SituacaoCertificado;
import br.com.doc.ingest.domain.consentimento.Finalidade;
import br.com.doc.ingest.domain.ledger.EntradaLedger;
import br.com.doc.ingest.domain.ledger.StatusNsu;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.model.Nsu;
import br.com.doc.ingest.domain.usecase.ReavaliarColetaUseCase;
import net.jqwik.api.*;
import net.jqwik.api.lifecycle.BeforeTry;
import org.jdbi.v3.core.Jdbi;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Propriedades da máquina de estados de {@code estado_coleta} contra o Postgres (CLAUDE.md §6.6, §15 item 2,
 * inv. 1 e 6): sequências aleatórias de conceder, revogar, reavaliar, confirmar lote e avançar o relógio.
 *
 * <p>{@code ShrinkingMode.FULL} (DA-31): evita shrinking em segundo plano disputando o schema com a próxima tentativa.
 */
class TransicoesColetaPropriedadesTest extends PostgresTestBase {

    private static final Instant INICIO = Instant.parse("2026-11-10T12:00:00Z");
    private static final Cnpj CNPJ = new Cnpj("11222333000181");
    private static final ChaveColeta CHAVE = new ChaveColeta(new FonteId("NFE_AN"), CNPJ, Ambiente.PRODUCAO);

    private static Jdbi admin;
    private static Jdbi app;
    private static RelogioManual relogio;
    private static JdbiConsentimentos consentimentos;
    private static JdbiEstadoColeta estados;
    private static ReavaliarColetaUseCase caso;

    private long tenant;
    private long empresa;

    enum Tipo { CONCEDER_PARA_SEMPRE, CONCEDER_COM_VALIDADE, REVOGAR, REAVALIAR, CONFIRMAR_LOTE, AVANCAR_RELOGIO }

    record Operacao(Tipo tipo, int alvo, int minutos) { }

    private static synchronized void garantePronto() {
        if (admin == null) {
            String schema = "transicoes_propriedades";
            UsuarioAppCatalogo.garantirPapeis();
            var ds = dataSourceNoSchema(schema);
            Migracoes.aplicar(ds);
            admin = Jdbi.create(ds);
            UsuarioAppCatalogo.ligarRlsDeEmpresa(admin, schema);
            app = UsuarioAppCatalogo.jdbi(admin, schema);
            relogio = new RelogioManual(INICIO);
            consentimentos = new JdbiConsentimentos(app, relogio);
            estados = new JdbiEstadoColeta(app, relogio);
            caso = new ReavaliarColetaUseCase(new JdbiConsentimentoColeta(app, relogio),
                    new JdbiTransicoesColeta(app, relogio), estados);
        }
    }

    @BeforeTry
    void limpa() {
        garantePronto();
        admin.useHandle(h -> h.execute("truncate estado_coleta_transicao, ledger_nsu, estado_coleta, consentimento, empresa, tenant cascade"));
        relogio.definir(INICIO);
        tenant = admin.withHandle(h -> h.createUpdate("insert into tenant (nome) values ('t')")
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
        empresa = admin.withHandle(h -> h.createUpdate("insert into empresa (tenant_id, cnpj, raiz_cnpj, razao_social, tipo, ambiente) "
                        + "values (:t, :c, :r, 'x', 'EMPRESA', 'PRODUCAO')")
                .bind("t", tenant).bind("c", CNPJ.valor()).bind("r", CNPJ.valor().substring(0, 8))
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
        estados.criarSeAusente(CHAVE);
    }

    @Provide
    Arbitrary<List<Operacao>> operacoes() {
        return Combinators.combine(Arbitraries.of(Tipo.class),
                        Arbitraries.integers().between(0, 5),
                        Arbitraries.integers().between(1, 120))
                .as(Operacao::new)
                .list().ofMinSize(1).ofMaxSize(14);
    }

    /** O que se observou: estados depois de cada operação, quantas mudanças, lotes aplicados e consentimento vigente após reavaliar. */
    record Execucao(List<EstadoColeta> estados, int mudancas, long lotesAplicados, List<Boolean> reavaliadoSemConsentimentoAtivo,
                    List<Boolean> mudouNaOperacao) { }

    @Property(tries = 15, shrinking = ShrinkingMode.FULL)
    void estadoGravadoSempreAlcancavelPelaMatriz(@ForAll("operacoes") List<Operacao> operacoes) {
        var e = executar(operacoes);

        EstadoColeta anterior = EstadoColeta.ATIVO;
        for (int i = 0; i < e.estados().size(); i++) {
            var atual = e.estados().get(i);
            if (atual != anterior) {
                assertThat(MaquinaEstadosColeta.permitida(anterior, atual, Ator.SISTEMA))
                        .as("passo %d: %s -> %s", i, anterior, atual).isTrue();
            }
            anterior = atual;
        }
    }

    @Property(tries = 15, shrinking = ShrinkingMode.FULL)
    void todaMudancaTemExatamenteUmaLinha(@ForAll("operacoes") List<Operacao> operacoes) {
        var e = executar(operacoes);

        long linhas = admin.withHandle(h -> h.createQuery("select count(*) from estado_coleta_transicao").mapTo(Long.class).one());
        assertThat(linhas).isEqualTo(e.mudancas());
    }

    @Property(tries = 15, shrinking = ShrinkingMode.FULL)
    void transicaoNuncaMudaCursorNemVersao(@ForAll("operacoes") List<Operacao> operacoes) {
        var e = executar(operacoes);

        var posicao = estados.carregar(CHAVE).orElseThrow();
        assertThat(posicao.versao()).isEqualTo(e.lotesAplicados());
        assertThat(posicao.ultNsu().valor()).isEqualTo(e.lotesAplicados());
    }

    @Property(tries = 15, shrinking = ShrinkingMode.FULL)
    void semConsentimentoVigenteNuncaFicaAtivoDepoisDeReavaliar(@ForAll("operacoes") List<Operacao> operacoes) {
        var e = executar(operacoes);

        assertThat(e.reavaliadoSemConsentimentoAtivo()).doesNotContain(true);
    }

    private Execucao executar(List<Operacao> operacoes) {
        var concessoes = new ArrayList<Long>();
        var observados = new ArrayList<EstadoColeta>();
        var semConsentimentoAtivo = new ArrayList<Boolean>();
        var mudou = new ArrayList<Boolean>();
        int mudancas = 0;
        long lotes = 0;
        EstadoColeta anterior = estados.estadoAtual(CHAVE).orElseThrow();
        for (var op : operacoes) {
            switch (op.tipo()) {
                case CONCEDER_PARA_SEMPRE -> concessoes.add(consentimentos.conceder(tenant, empresa,
                        Finalidade.COLETA_DFE, "tudo", "op", null, "contrato/1"));
                case CONCEDER_COM_VALIDADE -> concessoes.add(consentimentos.conceder(tenant, empresa,
                        Finalidade.COLETA_DFE, "tudo", "op", relogio.instant().plus(Duration.ofMinutes(op.minutos())), "contrato/1"));
                case REVOGAR -> {
                    if (!concessoes.isEmpty()) {
                        consentimentos.revogar(tenant, concessoes.get(op.alvo() % concessoes.size()), "op");
                    }
                }
                case AVANCAR_RELOGIO -> relogio.avancar(Duration.ofMinutes(op.minutos()));
                case CONFIRMAR_LOTE -> {
                    var lida = estados.carregar(CHAVE).orElseThrow();
                    long novo = lida.ultNsu().valor() + 1;
                    var r = estados.confirmarLote(new ConfirmacaoLote(lida, new Cursor(Long.toString(novo)), new Nsu(novo),
                            List.of(new EntradaLedger(new Nsu(novo), StatusNsu.RESUMO))));
                    if (r instanceof ResultadoCas.Aplicado) {
                        lotes++;
                    }
                }
                case REAVALIAR -> {
                    caso.reavaliar(CHAVE, SituacaoCertificado.VALIDO, false);
                    boolean vigente = consentimentos.vigente(tenant, empresa, Finalidade.COLETA_DFE);
                    semConsentimentoAtivo.add(!vigente && estados.estadoAtual(CHAVE).orElseThrow() == EstadoColeta.ATIVO);
                }
            }
            var atual = estados.estadoAtual(CHAVE).orElseThrow();
            if (atual != anterior) {
                mudancas++;
            }
            mudou.add(atual != anterior);
            observados.add(atual);
            anterior = atual;
        }
        return new Execucao(observados, mudancas, lotes, semConsentimentoAtivo, mudou);
    }
}
