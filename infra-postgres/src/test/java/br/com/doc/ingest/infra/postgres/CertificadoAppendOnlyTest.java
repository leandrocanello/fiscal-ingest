package br.com.doc.ingest.infra.postgres;

import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Invariante 6 por escolha da DA-68: certificado não muda nem some, nem para o dono; o papel da aplicação só lê e insere. */
class CertificadoAppendOnlyTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();

    private Jdbi admin;

    @BeforeEach
    void prepara() {
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema("certificado_append_only_" + CONTADOR.incrementAndGet());
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        admin.useHandle(h -> {
            long tenant = CertificadoRlsTest.novoTenant(h);
            long empresa = CertificadoRlsTest.novaEmpresa(h, tenant);
            CertificadoRlsTest.inserir(h, tenant, empresa, "a".repeat(64));
        });
    }

    private boolean papelTem(String privilegio) {
        return admin.withHandle(h -> h.createQuery("select has_table_privilege('fiscal_app', 'certificado', :p)")
                .bind("p", privilegio).mapTo(Boolean.class).one());
    }

    @Test
    void updateEDeleteRecusadosAteParaODono() {
        assertThatThrownBy(() -> admin.useHandle(h -> h.execute("update certificado set enviado_por = 'outro'")))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> admin.useHandle(h -> h.execute("delete from certificado")))
                .hasMessageContaining("append-only");

        List<String> enviadoPor = admin.withHandle(h -> h.createQuery("select enviado_por from certificado")
                .mapTo(String.class).list());
        assertThat(enviadoPor).containsExactly("teste");
    }

    @Test
    void papelAppLeEInsere() {
        assertThat(papelTem("SELECT")).isTrue();
        assertThat(papelTem("INSERT")).isTrue();
    }

    @Test
    void papelAppSemUpdateDeleteNemTruncate() {
        assertThat(papelTem("UPDATE")).isFalse();
        assertThat(papelTem("DELETE")).isFalse();
        assertThat(papelTem("TRUNCATE")).isFalse();
    }
}
