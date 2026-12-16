package br.com.doc.ingest.infra.postgres;

import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Esquema de ativação do agente e trilha {@code agente_evento} (V28; E5-S09, DA-113): o código de uso único fica só
 * como SHA-256 hex, os estados exigem as colunas que os definem e a trilha é append-only (inv. 6).
 */
class AgenteAtivacaoEsquemaTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final String HASH_A = "a".repeat(64);
    private static final String HASH_B = "b".repeat(64);

    private Jdbi jdbi;
    private long tenantA;
    private long tenantB;

    @BeforeEach
    void prepara() {
        DataSource ds = dataSourceNoSchema("agente_ativacao_esquema_" + CONTADOR.incrementAndGet());
        Migracoes.aplicar(ds);
        jdbi = Jdbi.create(ds);
        tenantA = jdbi.withHandle(AgenteAtivacaoEsquemaTest::novoTenant);
        tenantB = jdbi.withHandle(AgenteAtivacaoEsquemaTest::novoTenant);
    }

    private static long novoTenant(Handle h) {
        return h.createUpdate("insert into tenant (nome) values ('t')")
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
    }

    private long pendente(long tenant, String codigoHash) {
        return jdbi.withHandle(h -> h.createUpdate("insert into agente (tenant_id, nome, status, codigo_ativacao_hash, "
                        + "codigo_expira_em) values (:t, 'agente', 'PENDENTE', :c, now() + interval '24 hours')")
                .bind("t", tenant).bind("c", codigoHash)
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    private void executar(String sql) {
        jdbi.useHandle(h -> h.execute(sql));
    }

    private void evento(long tenant, long agente, String tipo, String ator) {
        jdbi.useHandle(h -> h.createUpdate("insert into agente_evento (tenant_id, agente_id, tipo, ator, ocorrido_em) "
                        + "values (:t, :a, :tipo, :ator, now())")
                .bind("t", tenant).bind("a", agente).bind("tipo", tipo).bind("ator", ator).execute());
    }

    private long contaEventos() {
        return jdbi.withHandle(h -> h.createQuery("select count(*) from agente_evento").mapTo(Long.class).one());
    }

    @Test
    void agenteGanhaHashDoCodigoExpiracaoECriadoEm() {
        long id = pendente(tenantA, HASH_A);

        var linha = jdbi.withHandle(h -> h.createQuery(
                        "select codigo_ativacao_hash, codigo_expira_em is not null as expira, criado_em is not null as criado "
                                + "from agente where id = :id")
                .bind("id", id).mapToMap().one());
        assertThat(linha).containsEntry("codigo_ativacao_hash", HASH_A)
                .containsEntry("expira", true).containsEntry("criado", true);
    }

    @Test
    void hashDoCodigoEhUnico() {
        pendente(tenantA, HASH_A);

        assertThatThrownBy(() -> pendente(tenantB, HASH_A)).hasMessageContaining("duplicate key");
    }

    @Test
    void pendenteExigeExpiracao() {
        assertThatThrownBy(() -> executar("insert into agente (tenant_id, nome, status, codigo_ativacao_hash) values ("
                + tenantA + ", 'x', 'PENDENTE', '" + HASH_A + "')")).hasMessageContaining("check constraint");
    }

    @Test
    void ativoExigeCredencialEAtivadoEm() {
        assertThatThrownBy(() -> executar("insert into agente (tenant_id, nome, status, ativado_em) values ("
                + tenantA + ", 'x', 'ATIVO', now())")).hasMessageContaining("check constraint");
        assertThatThrownBy(() -> executar("insert into agente (tenant_id, nome, status, credencial_hash) values ("
                + tenantA + ", 'x', 'ATIVO', '" + HASH_A + "')")).hasMessageContaining("check constraint");
        assertThatCode(() -> executar("insert into agente (tenant_id, nome, status, credencial_hash, ativado_em) values ("
                + tenantA + ", 'x', 'ATIVO', '" + HASH_A + "', now())")).doesNotThrowAnyException();
    }

    @Test
    void revogadoExigeRevogadoEm() {
        long id = pendente(tenantA, HASH_A);

        assertThatThrownBy(() -> executar("update agente set status = 'REVOGADO' where id = " + id))
                .hasMessageContaining("check constraint");
        assertThatCode(() -> executar("update agente set status = 'REVOGADO', revogado_em = now() where id = " + id))
                .doesNotThrowAnyException();
    }

    @Test
    void bancoGuardaSoHashes() {
        for (String naoHash : new String[] {"ABCD-EFGH-JKMN-PQRS", "ABCDEFGHJKMNPQRS", "A".repeat(64), "g".repeat(64)}) {
            assertThatThrownBy(() -> pendente(tenantA, naoHash)).as(naoHash).hasMessageContaining("check constraint");
        }
        List<String> colunasDeSegredo = jdbi.withHandle(h -> h.createQuery("""
                        select column_name from information_schema.columns
                         where table_schema = current_schema() and table_name = 'agente'
                           and (column_name like '%token%' or column_name like '%codigo%'
                                or column_name like '%credencial%' or column_name like '%senha%')
                         order by column_name""")
                .mapTo(String.class).list());
        assertThat(colunasDeSegredo)
                .containsExactly("codigo_ativacao_hash", "codigo_expira_em", "credencial_hash");
    }

    @Test
    void papelDaAplicacaoInsereEAtualizaSoStatusRevogacaoEHashDoCodigo() {
        assertThat(tabelaTem("INSERT")).isTrue();
        assertThat(tabelaTem("DELETE")).isFalse();
        assertThat(tabelaTem("UPDATE")).as("update na tabela inteira").isFalse();
        for (String coluna : new String[] {"status", "revogado_em", "codigo_ativacao_hash"}) {
            assertThat(colunaTem(coluna, "UPDATE")).as(coluna).isTrue();
        }
        for (String coluna : new String[] {"id", "tenant_id", "nome", "so", "versao", "credencial_hash", "ativado_em",
                "codigo_expira_em", "criado_em"}) {
            assertThat(colunaTem(coluna, "UPDATE")).as(coluna).isFalse();
        }
    }

    private boolean tabelaTem(String privilegio) {
        return tabelaTem("agente", privilegio);
    }

    private boolean tabelaTem(String tabela, String privilegio) {
        Boolean tem = jdbi.withHandle(h -> h.createQuery("select has_table_privilege('fiscal_app', :t, :p)")
                .bind("t", tabela).bind("p", privilegio).mapTo(Boolean.class).one());
        return tem;
    }

    private boolean colunaTem(String coluna, String privilegio) {
        Boolean tem = jdbi.withHandle(h -> h.createQuery("select has_column_privilege('fiscal_app', 'agente', :c, :p)")
                .bind("c", coluna).bind("p", privilegio).mapTo(Boolean.class).one());
        return tem;
    }

    @Test
    void agenteEventoAceitaTiposEAtoresConhecidos() {
        long agente = pendente(tenantA, HASH_A);

        assertThatCode(() -> {
            evento(tenantA, agente, "CODIGO_EMITIDO", "OPERADOR");
            evento(tenantA, agente, "ATIVADO", "AGENTE");
            evento(tenantA, agente, "REVOGADO", "SISTEMA");
        }).doesNotThrowAnyException();
        assertThatThrownBy(() -> evento(tenantA, agente, "OUTRO", "AGENTE")).hasMessageContaining("check constraint");
        assertThatThrownBy(() -> evento(tenantA, agente, "ATIVADO", "INTRUSO")).hasMessageContaining("check constraint");
        assertThat(contaEventos()).isEqualTo(3);
    }

    @Test
    void agenteEventoTemFkCompostaComTenant() {
        long agenteDeB = pendente(tenantB, HASH_B);

        assertThatThrownBy(() -> evento(tenantA, agenteDeB, "ATIVADO", "AGENTE")).hasMessageContaining("foreign key");
    }

    @Test
    void updateEDeleteEmAgenteEventoSaoRecusados() {
        long agente = pendente(tenantA, HASH_A);
        evento(tenantA, agente, "CODIGO_EMITIDO", "OPERADOR");

        assertThatThrownBy(() -> executar("update agente_evento set tipo = 'REVOGADO'")).hasMessageContaining("append-only");
        assertThatThrownBy(() -> executar("delete from agente_evento")).hasMessageContaining("append-only");
        assertThat(contaEventos()).isEqualTo(1);
    }

    @Test
    void papelDaAplicacaoSoLeEInsereNaTrilha() {
        for (String privilegio : new String[] {"SELECT", "INSERT"}) {
            assertThat(tabelaTem("agente_evento", privilegio)).as(privilegio).isTrue();
        }
        for (String privilegio : new String[] {"UPDATE", "DELETE", "TRUNCATE"}) {
            assertThat(tabelaTem("agente_evento", privilegio)).as(privilegio).isFalse();
        }
    }
}
