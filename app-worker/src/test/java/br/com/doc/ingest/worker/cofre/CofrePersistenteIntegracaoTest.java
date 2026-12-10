package br.com.doc.ingest.worker.cofre;

import br.com.doc.ingest.adapter.fake.BlobStoreEmMemoria;
import br.com.doc.ingest.certvault.CofreLocal;
import br.com.doc.ingest.certvault.ConfiancaIcp;
import br.com.doc.ingest.certvault.EnvelopeCifrado;
import br.com.doc.ingest.certvault.GeradorCertificadoDeTeste;
import br.com.doc.ingest.certvault.GeradorCertificadoDeTeste.CertificadoTitular;
import br.com.doc.ingest.certvault.KekLocal;
import br.com.doc.ingest.certvault.RegistroAlertasVencimentoEmMemoria;
import br.com.doc.ingest.certvault.RelogioManual;
import br.com.doc.ingest.certvault.ValidadorPfx;
import br.com.doc.ingest.domain.adapter.Credencial;
import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.cofre.AlertaVencimento;
import br.com.doc.ingest.domain.cofre.CertificadoGuardado;
import br.com.doc.ingest.domain.cofre.PedidoGuarda;
import br.com.doc.ingest.domain.cofre.PoliticaAlertaVencimento;
import br.com.doc.ingest.domain.cofre.ResultadoAbertura;
import br.com.doc.ingest.domain.cofre.ResultadoGuarda;
import br.com.doc.ingest.domain.cofre.TipoAlerta;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.usecase.VerificarVencimentosUseCase;
import br.com.doc.ingest.infra.postgres.JdbiRepositorioCertificados;
import br.com.doc.ingest.infra.postgres.Migracoes;
import br.com.doc.ingest.infra.postgres.PostgresTestBase;
import br.com.doc.ingest.infra.postgres.UsuarioAppCatalogo;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Cofre persistente de ponta a ponta (E4-S06): {@link CofreLocal} real com {@link JdbiRepositorioCertificados}
 * no Postgres (Testcontainers, login sem superuser: a RLS vale), blob store em memória e KEK local.
 * Só certificados sintéticos (inv. 14).
 */
@DisplayName("Cofre persistente no Postgres (E4-S06)")
class CofrePersistenteIntegracaoTest extends PostgresTestBase {

    private static final AtomicInteger CONTADOR = new AtomicInteger();
    private static final Instant AGORA = Instant.parse("2026-11-20T12:00:00Z");
    private static final Instant DE = AGORA.minus(Duration.ofDays(300));
    private static final Instant ATE = AGORA.plus(Duration.ofDays(200));
    private static final String CNPJ_A = "11222333000181";
    private static final String CNPJ_B = "12345678000195";
    private static final char[] SENHA = "s3nh@-sintetica".toCharArray();

    private final GeradorCertificadoDeTeste gerador = new GeradorCertificadoDeTeste(DE, ATE);
    private final RelogioManual relogio = new RelogioManual(AGORA);
    private final ValidadorPfx validador = new ValidadorPfx(
            new ConfiancaIcp(Set.of(gerador.raiz()), List.of(gerador.intermediaria())),
            relogio, ValidadorPfx.LIMITE_PADRAO_BYTES);
    private final EnvelopeCifrado envelope = new EnvelopeCifrado();
    private final KekLocal keks = new KekLocal("kek-1", Map.of("kek-1", chave((byte) 1)));
    private final BlobStoreEmMemoria blobs = new BlobStoreEmMemoria();

    private Jdbi admin;
    private Jdbi app;
    private long tenantA;
    private long titularA;

    @BeforeEach
    void prepara() {
        String schema = "cofre_persistente_" + CONTADOR.incrementAndGet();
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = dataSourceNoSchema(schema);
        Migracoes.aplicar(ds);
        admin = Jdbi.create(ds);
        app = UsuarioAppCatalogo.jdbi(admin, schema);
        tenantA = novoTenant();
        titularA = empresa(tenantA, CNPJ_A);
    }

    // ===== cenários =====

    @Test
    @DisplayName("certificado guardado por um cofre abre numa outra instância (sobrevive a reinício)")
    void guardadoAbreEmOutraInstanciaDoCofre() {
        byte[] pfx = gerador.pfxModerno(gerador.titular(CNPJ_A), SENHA);
        CertificadoGuardado c = guardado(novoCofre(blobs).guardar(pedido(tenantA, titularA, CNPJ_A, pfx.clone())));

        ResultadoAbertura aberto = novoCofre(blobs).abrir(tenantA, c.id());

        assertThat(aberto).isInstanceOf(ResultadoAbertura.Aberto.class);
        Credencial credencial = ((ResultadoAbertura.Aberto) aberto).credencial();
        assertThat(credencial.pfx()).isEqualTo(pfx);
        assertThat(credencial.senha()).isEqualTo(SENHA);
        assertThat(new JdbiRepositorioCertificados(app).buscar(tenantA, c.id())).contains(c);
    }

    @Test
    @DisplayName("reenvio do mesmo .pfx devolve o mesmo id e não cria outra linha")
    void reenvioDoMesmoPfxNaoCriaOutraLinha() {
        byte[] pfx = gerador.pfxModerno(gerador.titular(CNPJ_A), SENHA);
        CertificadoGuardado primeiro = guardado(novoCofre(blobs).guardar(pedido(tenantA, titularA, CNPJ_A, pfx.clone())));
        CertificadoGuardado segundo = guardado(novoCofre(blobs).guardar(pedido(tenantA, titularA, CNPJ_A, pfx.clone())));

        assertThat(segundo.id()).isEqualTo(primeiro.id());
        assertThat(linhasDeCertificado()).isEqualTo(1);
    }

    @Test
    @DisplayName("outro tenant recebe NaoEncontrado ao abrir o certificado de A")
    void outroTenantRecebeNaoEncontrado() {
        long tenantB = novoTenant();
        empresa(tenantB, CNPJ_B);
        byte[] pfx = gerador.pfxModerno(gerador.titular(CNPJ_A), SENHA);
        CertificadoGuardado c = guardado(novoCofre(blobs).guardar(pedido(tenantA, titularA, CNPJ_A, pfx)));

        assertThat(novoCofre(blobs).abrir(tenantB, c.id())).isInstanceOf(ResultadoAbertura.NaoEncontrado.class);
    }

    @Test
    @DisplayName("falha no blob store não cria linha no banco (inv. 5: grave primeiro)")
    void falhaNoBlobStoreNaoCriaLinha() {
        BlobStore quebrado = new BlobStore() {
            @Override
            public BlobRef gravar(String chave, byte[] conteudo, String sha256) {
                throw new IllegalStateException("blob store fora do ar");
            }

            @Override
            public Optional<byte[]> ler(BlobRef ref) {
                return Optional.empty();
            }
        };
        byte[] pfx = gerador.pfxModerno(gerador.titular(CNPJ_A), SENHA);

        assertThatThrownBy(() -> novoCofre(quebrado).guardar(pedido(tenantA, titularA, CNPJ_A, pfx.clone())))
                .isInstanceOf(IllegalStateException.class);

        assertThat(linhasDeCertificado()).isZero();
        assertThat(novoCofre(blobs).guardar(pedido(tenantA, titularA, CNPJ_A, pfx.clone())))
                .isInstanceOf(ResultadoGuarda.Guardado.class);
        assertThat(linhasDeCertificado()).isEqualTo(1);
    }

    @Test
    @DisplayName("VerificarVencimentosUseCase lê do banco os certificados de todos os tenants")
    void verificarVencimentosLeDoBanco() {
        long tenantB = novoTenant();
        long titularB = empresa(tenantB, CNPJ_B);
        Instant venceEm10Dias = AGORA.plus(Duration.ofDays(10));
        CertificadoTitular certA = gerador.titularComValidade(CNPJ_A, DE, venceEm10Dias);
        CertificadoTitular certB = gerador.titularComValidade(CNPJ_B, DE, venceEm10Dias);
        CertificadoGuardado a = guardado(novoCofre(blobs).guardar(
                pedido(tenantA, titularA, CNPJ_A, gerador.pfxModerno(certA, SENHA))));
        CertificadoGuardado b = guardado(novoCofre(blobs).guardar(
                pedido(tenantB, titularB, CNPJ_B, gerador.pfxModerno(certB, SENHA))));
        List<AlertaVencimento> notificados = new ArrayList<>();

        new VerificarVencimentosUseCase(new JdbiRepositorioCertificados(app), PoliticaAlertaVencimento.padrao(),
                new RegistroAlertasVencimentoEmMemoria(), notificados::add, relogio).executar();

        assertThat(notificados)
                .extracting(AlertaVencimento::tenantId, AlertaVencimento::certificadoId, AlertaVencimento::tipo)
                .containsExactlyInAnyOrder(
                        tuple(tenantA, a.id(), new TipoAlerta.Marco(Duration.ofDays(15))),
                        tuple(tenantB, b.id(), new TipoAlerta.Marco(Duration.ofDays(15))));
    }

    // ===== apoio =====

    /** Cada chamada é uma instância nova do cofre, como depois de um reinício; o banco é o mesmo. */
    private CofreLocal novoCofre(BlobStore blobStore) {
        return new CofreLocal(validador, envelope, keks, blobStore, new JdbiRepositorioCertificados(app), relogio);
    }

    private static PedidoGuarda pedido(long tenant, long titular, String cnpj, byte[] pfx) {
        return new PedidoGuarda(tenant, titular, new Cnpj(cnpj), pfx, SENHA.clone(), "operador@escritorio");
    }

    private static CertificadoGuardado guardado(ResultadoGuarda resultado) {
        assertThat(resultado).isInstanceOf(ResultadoGuarda.Guardado.class);
        return ((ResultadoGuarda.Guardado) resultado).certificado();
    }

    private long linhasDeCertificado() {
        return admin.withHandle(h -> h.createQuery("select count(*) from certificado").mapTo(Long.class).one());
    }

    private long novoTenant() {
        return admin.withHandle(h -> h.createUpdate("insert into tenant (nome) values ('t')")
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    private long empresa(long tenantId, String cnpj) {
        return admin.withHandle(h -> h.createUpdate("insert into empresa "
                        + "(tenant_id, cnpj, raiz_cnpj, razao_social, tipo, ambiente, ativo) "
                        + "values (:t, :c, :r, 'Empresa Sintetica', 'EMPRESA', 'HOMOLOGACAO', true)")
                .bind("t", tenantId).bind("c", cnpj).bind("r", cnpj.substring(0, 8))
                .executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
    }

    private static byte[] chave(byte valor) {
        byte[] chave = new byte[32];
        Arrays.fill(chave, valor);
        return chave;
    }
}
