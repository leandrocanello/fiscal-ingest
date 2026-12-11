package br.com.doc.ingest.cli;

import br.com.doc.ingest.domain.consentimento.Finalidade;
import br.com.doc.ingest.infra.postgres.JdbiConsentimentos;
import br.com.doc.ingest.infra.postgres.Migracoes;
import br.com.doc.ingest.infra.postgres.PostgresTestBase;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** E4-S08: `consentimento` da CLI (§7.1, §14; append-only, inv. 6). */
class ConsentimentoCliTest extends PostgresTestBase {

    private static final String SCHEMA = "cli_consentimento";
    private static DataSource ds;
    private static Jdbi jdbi;

    private final ByteArrayOutputStream bufSaida = new ByteArrayOutputStream();
    private final ByteArrayOutputStream bufErro = new ByteArrayOutputStream();

    @BeforeAll
    static void preparar() {
        ds = dataSourceNoSchema(SCHEMA);
        Migracoes.aplicar(ds);
        jdbi = Jdbi.create(ds);
    }

    private PrintStream saida() {
        return new PrintStream(bufSaida);
    }

    private long tenant(String nome) {
        bufSaida.reset();
        new ComandoTenant(ds, saida(), new PrintStream(bufErro)).executar(Argumentos.interpretar("tenant",
                List.of("--nome", nome)));
        return Long.parseLong(bufSaida.toString().trim());
    }

    private long empresa(long tenant, String cnpj) {
        bufSaida.reset();
        new ComandoEmpresa(ds, saida(), new PrintStream(bufErro)).executar(Argumentos.interpretar("empresa",
                List.of("--tenant", Long.toString(tenant), "--cnpj", cnpj, "--razao-social", "Emp",
                        "--tipo", "EMPRESA", "--ambiente", "HOMOLOGACAO")));
        return Long.parseLong(bufSaida.toString().trim());
    }

    private int consentir(long tenant, long empresa, String... extras) {
        List<String> op = new ArrayList<>(List.of("--tenant", Long.toString(tenant), "--empresa",
                Long.toString(empresa), "--finalidade", "COLETA_DFE"));
        op.addAll(List.of(extras));
        return new ComandoConsentimento(ds, Clock.systemUTC(), saida(), new PrintStream(bufErro))
                .executar(Argumentos.interpretar("consentimento", op));
    }

    private long linhas(long empresa) {
        return jdbi.withHandle(h -> h.createQuery("select count(*) from consentimento where empresa_id = :e")
                .bind("e", empresa).mapTo(Long.class).one());
    }

    @Test
    void concedeEFicaVigente() {
        long t = tenant("T1");
        long e = empresa(t, "11222333000181");

        assertThat(consentir(t, e, "--evidencia", "contrato-1", "--operador", "op@x")).isZero();

        assertThat(new JdbiConsentimentos(jdbi, Clock.systemUTC()).vigente(t, e, Finalidade.COLETA_DFE)).isTrue();
    }

    @Test
    void rodarDeNovoCriaLinhaNova() {
        long t = tenant("T2");
        long e = empresa(t, "45723174000110");
        consentir(t, e, "--evidencia", "c", "--operador", "op");
        consentir(t, e, "--evidencia", "c", "--operador", "op");
        assertThat(linhas(e)).isEqualTo(2);
    }

    @Test
    void semEvidenciaOuOperadorSaiComDois() {
        long t = tenant("T3");
        long e = empresa(t, "11444777000161");
        var cli = new ClienteCli(java.util.Map.of("consentimento",
                new ComandoConsentimento(ds, Clock.systemUTC(), saida(), new PrintStream(bufErro))), saida(),
                new PrintStream(bufErro));
        String[] base = {"consentimento", "--tenant", Long.toString(t), "--empresa", Long.toString(e),
                "--finalidade", "COLETA_DFE"};
        String[] semOperador = java.util.Arrays.copyOf(base, base.length + 2);
        semOperador[base.length] = "--evidencia";
        semOperador[base.length + 1] = "c";
        String[] semEvidencia = java.util.Arrays.copyOf(base, base.length + 2);
        semEvidencia[base.length] = "--operador";
        semEvidencia[base.length + 1] = "o";
        assertThat(cli.executar(semOperador)).isEqualTo(2);
        assertThat(cli.executar(semEvidencia)).isEqualTo(2);
        assertThat(linhas(e)).isZero();
    }

    @Test
    void empresaDeOutroTenantSaiComUmSemInserir() {
        long t1 = tenant("T4");
        long t2 = tenant("T5");
        long e = empresa(t1, "11222333000181");

        assertThat(consentir(t2, e, "--evidencia", "c", "--operador", "o")).isEqualTo(1);
        assertThat(linhas(e)).isZero();
    }
}
