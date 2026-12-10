package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.coleta.Ator;
import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.coleta.EstadoColeta;
import br.com.doc.ingest.domain.coleta.ResultadoTransicao;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** {@code JdbiTransicoesColeta} contra Postgres real, como {@code fiscal_app}. */
class JdbiTransicoesColetaTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final Instant AGORA = Instant.parse("2026-11-10T12:00:00Z");
    private static final ChaveColeta CHAVE =
            new ChaveColeta(new FonteId("NFE_AN"), new Cnpj("11222333000181"), Ambiente.PRODUCAO);

    private Jdbi admin;
    private RelogioManual relogio;
    private JdbiTransicoesColeta transicoes;

    @BeforeEach
    void prepara() {
        String schema = "jdbi_transicoes_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        relogio = new RelogioManual(AGORA);
        Jdbi app = UsuarioAppCatalogo.jdbi(admin, schema);
        new JdbiEstadoColeta(app, relogio).criarSeAusente(CHAVE);
        transicoes = new JdbiTransicoesColeta(app, relogio);
    }

    private String estado() {
        return admin.withHandle(h -> h.createQuery("select estado from estado_coleta").mapTo(String.class).one());
    }

    private long linhas() {
        return admin.withHandle(h -> h.createQuery("select count(*) from estado_coleta_transicao").mapTo(Long.class).one());
    }

    @Test
    void transicaoPermitidaGravaEstadoEUmaLinha() {
        var r = transicoes.transicionar(CHAVE, EstadoColeta.ATIVO, EstadoColeta.CERT_VENCIDO, "vencido", Ator.SISTEMA);

        assertThat(r).isEqualTo(new ResultadoTransicao.Aplicada(EstadoColeta.ATIVO, EstadoColeta.CERT_VENCIDO));
        assertThat(estado()).isEqualTo("CERT_VENCIDO");
        assertThat(linhas()).isEqualTo(1);
    }

    @Test
    void transicaoRecusadaPelaMaquinaNaoGravaNada() {
        // BLOQUEADO_ATE é derivado, nunca gravado (DA-51).
        var r = transicoes.transicionar(CHAVE, EstadoColeta.ATIVO, EstadoColeta.BLOQUEADO_ATE, "x", Ator.SISTEMA);

        assertThat(r).isInstanceOf(ResultadoTransicao.Recusada.class);
        assertThat(estado()).isEqualTo("ATIVO");
        assertThat(linhas()).isZero();
    }

    @Test
    void estadoMudouNoMeioDevolveConflitoSemEfeito() {
        admin.useHandle(h -> h.execute("update estado_coleta set estado = 'PAUSADO_PELO_CLIENTE'"));

        var r = transicoes.transicionar(CHAVE, EstadoColeta.ATIVO, EstadoColeta.CERT_VENCIDO, "vencido", Ator.SISTEMA);

        assertThat(r).isEqualTo(new ResultadoTransicao.Conflito(EstadoColeta.PAUSADO_PELO_CLIENTE));
        assertThat(estado()).isEqualTo("PAUSADO_PELO_CLIENTE");
        assertThat(linhas()).isZero();
    }

    @Test
    void mesmoEstadoNaoGravaLinha() {
        var r = transicoes.transicionar(CHAVE, EstadoColeta.ATIVO, EstadoColeta.ATIVO, "nada", Ator.SISTEMA);

        assertThat(r).isEqualTo(new ResultadoTransicao.SemMudanca());
        assertThat(linhas()).isZero();
    }

    @Test
    void transicaoNaoMexeEmCursorVersaoLeaseNemBloqueio() {
        admin.useHandle(h -> h.execute("update estado_coleta set cursor_token = 'c9', ult_nsu = 9, max_nsu = 12, versao = 4, "
                + "bloqueado_ate = '2026-11-10T13:00:00Z', due_at = '2026-11-10T13:00:00Z', "
                + "lease_owner = 'w1', lease_ate = '2026-11-10T12:05:00Z'"));
        Map<String, Object> antes = colunasQueNaoMudam();

        relogio.avancar(Duration.ofMinutes(1));
        transicoes.transicionar(CHAVE, EstadoColeta.ATIVO, EstadoColeta.PAUSADO_PELO_CLIENTE, "pausa", Ator.OPERADOR);

        assertThat(colunasQueNaoMudam()).isEqualTo(antes);
        assertThat(estado()).isEqualTo("PAUSADO_PELO_CLIENTE");
    }

    private Map<String, Object> colunasQueNaoMudam() {
        return admin.withHandle(h -> h.createQuery("select cursor_token, ult_nsu, max_nsu, versao, bloqueado_ate, due_at, "
                        + "lease_owner, lease_ate, certificado_id from estado_coleta").mapToMap().one());
    }

    @Test
    void motivoEAtorFicamNaLinha() {
        relogio.avancar(Duration.ofMinutes(2));
        transicoes.transicionar(CHAVE, EstadoColeta.ATIVO, EstadoColeta.CONSENTIMENTO_REVOGADO, "revogado pelo tenant", Ator.OPERADOR);

        Map<String, Object> linha = admin.withHandle(h -> h.createQuery("select * from estado_coleta_transicao").mapToMap().one());
        assertThat(linha).containsEntry("fonte", "NFE_AN").containsEntry("cnpj_consultado", "11222333000181")
                .containsEntry("ambiente", "PRODUCAO").containsEntry("de", "ATIVO")
                .containsEntry("para", "CONSENTIMENTO_REVOGADO").containsEntry("motivo", "revogado pelo tenant")
                .containsEntry("ator", "OPERADOR");
        assertThat(((java.sql.Timestamp) linha.get("ocorrido_em")).toInstant()).isEqualTo(AGORA.plus(Duration.ofMinutes(2)));
    }

    @Test
    void motivoVazioEhRecusado() {
        assertThatThrownBy(() -> transicoes.transicionar(CHAVE, EstadoColeta.ATIVO, EstadoColeta.CERT_VENCIDO, " ", Ator.SISTEMA))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(List.of(linhas())).containsExactly(0L);
    }
}
