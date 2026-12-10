package br.com.doc.ingest.certvault;

import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.cofre.CertificadoGuardado;
import br.com.doc.ingest.domain.cofre.NovoCertificado;
import br.com.doc.ingest.domain.cofre.RepositorioCertificados;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FixturesFiscais;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Suíte de contrato de {@link RepositorioCertificados}: toda implementação (memória, Postgres) a estende.
 *
 * <p>Os ids de tenant e de titular passam por {@link #tenant(int)} e {@link #titular(long, int)}: no Postgres
 * a empresa titular pertence a um tenant só (FK composta), então "o titular 10 do tenant 2" é outra empresa.
 */
public abstract class RepositorioCertificadosContrato {

    private static final Instant INICIO = Instant.parse("2026-01-01T00:00:00Z");

    /** Repositório novo e vazio para cada teste. */
    protected abstract RepositorioCertificados novoRepositorio();

    /** Id do tenant de índice {@code n}; deve existir. Por padrão, o próprio {@code n}. */
    protected long tenant(int n) {
        return n;
    }

    /** Id da empresa titular de índice {@code n} dentro do tenant; deve existir. Por padrão, o próprio {@code n}. */
    protected long titular(long tenantId, int n) {
        return n;
    }

    private RepositorioCertificados repositorio;

    @BeforeEach
    void prepararRepositorio() {
        repositorio = novoRepositorio();
    }

    private NovoCertificado novo(long tenant, long titular, char hexFingerprint, Instant validoAte) {
        String hex = String.valueOf(hexFingerprint).repeat(64);
        return new NovoCertificado(tenant, titular, new Cnpj("11222333000181"), hex,
                new BlobRef("cofre/" + tenant + "/pfx.env", hex), new BlobRef("cofre/" + tenant + "/senha.env", hex),
                INICIO, validoAte, INICIO, "operador");
    }

    private CertificadoGuardado guardar(int tenantN, int titularN, char hexFingerprint, Instant validoAte) {
        long tenant = tenant(tenantN);
        return repositorio.registrarSeAusente(novo(tenant, titular(tenant, titularN), hexFingerprint, validoAte));
    }

    @Test
    @DisplayName("reenvio do mesmo fingerprint devolve o mesmo id e o registro original")
    void reenvioDoMesmoFingerprintDevolveOMesmoId() {
        CertificadoGuardado primeiro = guardar(1, 10, 'a', Instant.parse("2027-01-01T00:00:00Z"));
        CertificadoGuardado reenvio = guardar(1, 10, 'a', Instant.parse("2027-01-01T00:00:00Z"));

        assertThat(reenvio).isEqualTo(primeiro);
        assertThat(repositorio.doTitular(tenant(1), titular(tenant(1), 10))).hasSize(1);
    }

    @Test
    @DisplayName("mesmo fingerprint em outro titular ou em outro tenant gera outro id")
    void mesmoFingerprintEmOutroTitularOuTenantGeraOutroId() {
        Instant validoAte = Instant.parse("2027-01-01T00:00:00Z");
        CertificadoGuardado original = guardar(1, 10, 'a', validoAte);
        CertificadoGuardado outroTitular = guardar(1, 11, 'a', validoAte);
        CertificadoGuardado outroTenant = guardar(2, 10, 'a', validoAte);

        assertThat(List.of(original.id(), outroTitular.id(), outroTenant.id())).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("buscar devolve o registrado")
    void buscarDevolveORegistrado() {
        CertificadoGuardado guardado = guardar(1, 10, 'a', Instant.parse("2027-01-01T00:00:00Z"));

        assertThat(repositorio.buscar(tenant(1), guardado.id())).contains(guardado);
    }

    @Test
    @DisplayName("buscar por id de outro tenant é vazio")
    void buscarDeOutroTenantEhVazio() {
        CertificadoGuardado deOutro = guardar(2, 10, 'a', Instant.parse("2027-01-01T00:00:00Z"));
        guardar(1, 10, 'b', Instant.parse("2027-01-01T00:00:00Z"));

        assertThat(repositorio.buscar(tenant(1), deOutro.id())).isEmpty();
    }

    @Test
    @DisplayName("buscar id inexistente é vazio")
    void buscarIdInexistenteEhVazio() {
        CertificadoGuardado guardado = guardar(1, 10, 'a', Instant.parse("2027-01-01T00:00:00Z"));

        assertThat(repositorio.buscar(tenant(1), guardado.id() + 1_000_000)).isEmpty();
    }

    @Test
    @DisplayName("ida e volta preserva todos os campos (CNPJ alfanumérico, BlobRef com chave e sha)")
    void idaEVoltaPreservaTodosOsCampos() {
        long tenant = tenant(1);
        long titular = titular(tenant, 10);
        NovoCertificado novo = new NovoCertificado(tenant, titular, new Cnpj(FixturesFiscais.cnpj("AB12CD34EF56")),
                "0123456789abcdef".repeat(4),
                new BlobRef("cofre/x/pfx-1.env", "1".repeat(64)),
                new BlobRef("cofre/x/senha-1.env", "2".repeat(64)),
                Instant.parse("2026-03-04T05:06:07Z"), Instant.parse("2027-03-04T05:06:08Z"),
                Instant.parse("2026-03-10T11:12:13Z"), "operador@escritorio");

        CertificadoGuardado guardado = repositorio.registrarSeAusente(novo);
        CertificadoGuardado lido = repositorio.buscar(tenant, guardado.id()).orElseThrow();

        for (CertificadoGuardado c : List.of(guardado, lido)) {
            assertThat(c.id()).isPositive();
            assertThat(c.tenantId()).isEqualTo(tenant);
            assertThat(c.titularEmpresaId()).isEqualTo(titular);
            assertThat(c.cnpj()).isEqualTo(novo.cnpj());
            assertThat(c.fingerprint()).isEqualTo(novo.fingerprint());
            assertThat(c.pfxCifrado()).isEqualTo(novo.pfxCifrado());
            assertThat(c.senhaCifrada()).isEqualTo(novo.senhaCifrada());
            assertThat(c.validoDe()).isEqualTo(novo.validoDe());
            assertThat(c.validoAte()).isEqualTo(novo.validoAte());
            assertThat(c.enviadoEm()).isEqualTo(novo.enviadoEm());
            assertThat(c.enviadoPor()).isEqualTo(novo.enviadoPor());
        }
        assertThat(lido).isEqualTo(guardado);
    }

    @Test
    @DisplayName("reenvio concorrente do mesmo certificado devolve o mesmo id a todos")
    void reenvioConcorrenteDevolveOMesmoId() throws Exception {
        int threads = 8;
        long tenant = tenant(1);
        NovoCertificado novo = novo(tenant, titular(tenant, 10), 'a', Instant.parse("2027-01-01T00:00:00Z"));
        CyclicBarrier largada = new CyclicBarrier(threads);
        List<Future<CertificadoGuardado>> resultados = new ArrayList<>();

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < threads; i++) {
                resultados.add(executor.submit(() -> {
                    largada.await();
                    return repositorio.registrarSeAusente(novo);
                }));
            }
        }

        List<Long> ids = new ArrayList<>();
        for (Future<CertificadoGuardado> resultado : resultados) {
            ids.add(resultado.get().id());
        }
        assertThat(ids).hasSize(threads).containsOnly(ids.get(0));
        assertThat(repositorio.doTitular(tenant, titular(tenant, 10))).hasSize(1);
    }

    @Test
    @DisplayName("doTitular devolve todos os certificados do titular no tenant")
    void doTitularDevolveTodosOsCertificadosDoTitularNoTenant() {
        CertificadoGuardado a = guardar(1, 10, 'a', Instant.parse("2027-01-01T00:00:00Z"));
        CertificadoGuardado b = guardar(1, 10, 'b', Instant.parse("2028-01-01T00:00:00Z"));

        assertThat(repositorio.doTitular(tenant(1), titular(tenant(1), 10))).containsExactlyInAnyOrder(a, b);
    }

    @Test
    @DisplayName("doTitular ignora outro tenant e outro titular")
    void doTitularIgnoraOutroTenantEOutroTitular() {
        CertificadoGuardado meu = guardar(1, 10, 'a', Instant.parse("2027-01-01T00:00:00Z"));
        guardar(2, 10, 'a', Instant.parse("2027-01-01T00:00:00Z"));
        guardar(1, 11, 'c', Instant.parse("2027-01-01T00:00:00Z"));

        assertThat(repositorio.doTitular(tenant(1), titular(tenant(1), 10))).containsExactly(meu);
    }

    @Test
    @DisplayName("doTitular de titular sem certificado é vazio")
    void doTitularDeTitularSemCertificadoEhVazio() {
        guardar(1, 10, 'a', Instant.parse("2027-01-01T00:00:00Z"));

        assertThat(repositorio.doTitular(tenant(1), titular(tenant(1), 12))).isEmpty();
    }

    @Test
    @DisplayName("vencendoAte devolve só os com validoAte até o limite (inclusive)")
    void vencendoAteDevolveSoOsComValidoAteAteOLimite() {
        Instant limite = Instant.parse("2027-01-01T00:00:00Z");
        CertificadoGuardado antes = guardar(1, 10, 'a', limite.minusSeconds(1));
        CertificadoGuardado noLimite = guardar(1, 11, 'b', limite);
        guardar(1, 12, 'c', limite.plusSeconds(1));

        List<CertificadoGuardado> resultado = repositorio.vencendoAte(limite);

        assertThat(resultado).containsExactlyInAnyOrder(antes, noLimite);
    }

    @Test
    @DisplayName("vencendoAte junta certificados de todos os tenants")
    void vencendoAteJuntaTodosOsTenants() {
        Instant limite = Instant.parse("2027-01-01T00:00:00Z");
        CertificadoGuardado doTenant1 = guardar(1, 10, 'a', limite);
        CertificadoGuardado doTenant2 = guardar(2, 10, 'b', limite.minusSeconds(60));

        assertThat(repositorio.vencendoAte(limite)).containsExactlyInAnyOrder(doTenant1, doTenant2);
    }
}
