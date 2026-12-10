package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.certvault.RepositorioCertificadosContrato;
import br.com.doc.ingest.domain.cofre.RepositorioCertificados;
import br.com.doc.ingest.domain.model.FixturesFiscais;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.DisplayName;

import javax.sql.DataSource;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * {@code JdbiRepositorioCertificados} cumpre a mesma suíte de contrato do repositório em memória. Cada teste
 * tem schema próprio; tenants e empresas são criados como admin, e o repositório roda com o login da aplicação
 * (sem superuser: a RLS vale).
 */
@DisplayName("JdbiRepositorioCertificados cumpre o contrato de RepositorioCertificados")
class JdbiRepositorioCertificadosContratoTest extends RepositorioCertificadosContrato {

    private static final AtomicInteger CONTADOR = new AtomicInteger();

    private Jdbi admin;
    private final Map<Integer, Long> tenants = new HashMap<>();
    private final Map<String, Long> titulares = new HashMap<>();

    @Override
    protected RepositorioCertificados novoRepositorio() {
        String schema = "jdbi_repo_cert_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = PostgresTestBase.dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        tenants.clear();
        titulares.clear();
        return new JdbiRepositorioCertificados(UsuarioAppCatalogo.jdbi(admin, schema));
    }

    @Override
    protected long tenant(int n) {
        return tenants.computeIfAbsent(n, k -> admin.withHandle(CertificadoRlsTest::novoTenant));
    }

    @Override
    protected long titular(long tenantId, int n) {
        return titulares.computeIfAbsent(tenantId + "/" + n,
                k -> admin.withHandle(h -> {
                    // CNPJ distinto por titular: empresa tem UNIQUE (tenant_id, cnpj)
                    String cnpj = FixturesFiscais.cnpj(String.format("%012d", 11_222_333_0000L + titulares.size()));
                    return h.createUpdate("insert into empresa (tenant_id, cnpj, raiz_cnpj, razao_social, tipo, ambiente) "
                                    + "values (:t, :c, :r, 'e', 'EMPRESA', 'HOMOLOGACAO')")
                            .bind("t", tenantId).bind("c", cnpj).bind("r", cnpj.substring(0, 8))
                            .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one();
                }));
    }
}
