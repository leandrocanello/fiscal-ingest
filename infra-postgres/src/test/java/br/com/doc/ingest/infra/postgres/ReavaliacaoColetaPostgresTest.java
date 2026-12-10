package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.coleta.ChaveColeta;
import br.com.doc.ingest.domain.coleta.EstadoColeta;
import br.com.doc.ingest.domain.coleta.ResultadoTransicao;
import br.com.doc.ingest.domain.coleta.SituacaoCertificado;
import br.com.doc.ingest.domain.consentimento.Finalidade;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.domain.usecase.ReavaliarColetaUseCase;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** Revogar o consentimento leva a chave a {@code CONSENTIMENTO_REVOGADO}, com auditoria, tudo como {@code fiscal_app}. */
class ReavaliacaoColetaPostgresTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final Cnpj CNPJ = new Cnpj("11222333000181");
    private static final ChaveColeta CHAVE = new ChaveColeta(new FonteId("NFE_AN"), CNPJ, Ambiente.PRODUCAO);

    @Test
    void revogarNoTenantLevaAChaveAConsentimentoRevogadoComLinhaDeAuditoria() {
        String schema = "reavaliacao_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        Jdbi admin = Jdbi.create(ds);
        UsuarioAppCatalogo.ligarRlsDeEmpresa(admin, schema);
        Jdbi app = UsuarioAppCatalogo.jdbi(admin, schema);
        var relogio = new RelogioManual(Instant.parse("2026-11-10T12:00:00Z"));
        var consentimentos = new JdbiConsentimentos(app, relogio);
        var estados = new JdbiEstadoColeta(app, relogio);
        var caso = new ReavaliarColetaUseCase(new JdbiConsentimentoColeta(app, relogio),
                new JdbiTransicoesColeta(app, relogio), estados);

        long tenant = admin.withHandle(h -> h.createUpdate("insert into tenant (nome) values ('t')")
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
        long empresa = admin.withHandle(h -> h.createUpdate("insert into empresa (tenant_id, cnpj, raiz_cnpj, razao_social, tipo, ambiente) "
                        + "values (:t, :c, :r, 'x', 'EMPRESA', 'PRODUCAO')")
                .bind("t", tenant).bind("c", CNPJ.valor()).bind("r", CNPJ.valor().substring(0, 8))
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
        estados.criarSeAusente(CHAVE);
        long concessao = consentimentos.conceder(tenant, empresa, Finalidade.COLETA_DFE, "tudo", "op", null, "contrato/1");

        assertThat(caso.reavaliar(CHAVE, SituacaoCertificado.VALIDO, false)).isInstanceOf(ResultadoTransicao.SemMudanca.class);

        consentimentos.revogar(tenant, concessao, "op");
        var r = caso.reavaliar(CHAVE, SituacaoCertificado.VALIDO, false);

        assertThat(r).isEqualTo(new ResultadoTransicao.Aplicada(EstadoColeta.ATIVO, EstadoColeta.CONSENTIMENTO_REVOGADO));
        assertThat(estados.estadoAtual(CHAVE)).contains(EstadoColeta.CONSENTIMENTO_REVOGADO);
        long linhas = admin.withHandle(h -> h.createQuery("select count(*) from estado_coleta_transicao where para = 'CONSENTIMENTO_REVOGADO'")
                .mapTo(Long.class).one());
        assertThat(linhas).isEqualTo(1);
    }
}
