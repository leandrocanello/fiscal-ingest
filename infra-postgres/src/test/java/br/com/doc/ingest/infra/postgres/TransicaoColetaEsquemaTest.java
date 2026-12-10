package br.com.doc.ingest.infra.postgres;

import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Restrições da tabela {@code estado_coleta_transicao} (V16, D3 (a), inv. 6). Roda como superuser. */
class TransicaoColetaEsquemaTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();

    private Jdbi jdbi;

    @BeforeEach
    void prepara() {
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema("transicao_esquema_" + CONTADOR.incrementAndGet());
        Migracoes.aplicar(ds);
        jdbi = Jdbi.create(ds);
    }

    private void inserir(String de, String para, String ator) {
        jdbi.useHandle(h -> h.createUpdate("insert into estado_coleta_transicao "
                        + "(fonte, cnpj_consultado, ambiente, de, para, motivo, ator, ocorrido_em) "
                        + "values ('NFE_AN', '11222333000181', 'PRODUCAO', :de, :para, 'm', :ator, now())")
                .bind("de", de).bind("para", para).bind("ator", ator).execute());
    }

    private void executar(String sql) {
        jdbi.useHandle(h -> h.execute(sql));
    }

    private boolean papelTem(String privilegio) {
        return jdbi.withHandle(h -> h.createQuery("select has_table_privilege('fiscal_app', 'estado_coleta_transicao', :p)")
                .bind("p", privilegio).mapTo(Boolean.class).one());
    }

    @Test
    void updateEDeleteSaoRecusados() {
        inserir("ATIVO", "CERT_VENCIDO", "SISTEMA");

        assertThatThrownBy(() -> executar("update estado_coleta_transicao set motivo = 'x'"))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> executar("delete from estado_coleta_transicao")).hasMessageContaining("append-only");
    }

    @Test
    void estadoInvalidoEhRecusado() {
        assertThatThrownBy(() -> inserir("ATIVO", "QUALQUER", "SISTEMA")).hasMessageContaining("check constraint");
        assertThatThrownBy(() -> inserir("QUALQUER", "ATIVO", "SISTEMA")).hasMessageContaining("check constraint");
        assertThatThrownBy(() -> inserir("ATIVO", "CERT_VENCIDO", "ROBO")).hasMessageContaining("check constraint");
    }

    @Test
    void papelDaAplicacaoSoTemSelectEInsert() {
        assertThat(papelTem("SELECT")).isTrue();
        assertThat(papelTem("INSERT")).isTrue();
        assertThat(papelTem("UPDATE")).isFalse();
        assertThat(papelTem("DELETE")).isFalse();
        assertThat(papelTem("TRUNCATE")).isFalse();
    }
}
