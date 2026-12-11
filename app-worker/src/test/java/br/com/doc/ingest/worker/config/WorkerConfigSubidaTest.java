package br.com.doc.ingest.worker.config;

import br.com.doc.ingest.adapter.nfe.NfeNacionalAdapter;
import br.com.doc.ingest.adapter.nfe.cert.CacheSslContext;
import br.com.doc.ingest.adapter.nfe.cert.FornecedorTransporteMtls;
import br.com.doc.ingest.certvault.CofreLocal;
import br.com.doc.ingest.domain.adapter.SourceAdapter;
import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.cofre.CofreDeCertificados;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.infra.blob.S3BlobStore;
import br.com.doc.ingest.infra.blob.SeaweedFsTestBase;
import br.com.doc.ingest.infra.postgres.Migracoes;
import br.com.doc.ingest.infra.postgres.PostgresTestBase;
import br.com.doc.ingest.infra.postgres.RelayOutbox;
import br.com.doc.ingest.infra.postgres.UsuarioAppCatalogo;
import br.com.doc.ingest.worker.AplicacaoWorker;
import br.com.doc.ingest.worker.coleta.ColetaAutenticada;
import br.com.doc.ingest.worker.coleta.FabricaAdapterColeta;
import br.com.doc.ingest.worker.laco.LacoWorker;
import br.com.doc.ingest.worker.outbox.RoteadorOutbox;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Subida do worker com a composição real (E4-S07): Postgres migrado <b>antes</b> do contexto e acessado com
 * o login da aplicação (DA-93), SeaweedFS como S3, KEK local vinda do ambiente e agendamento desligado.
 * Nenhuma URL real do AN: o ambiente ligado aponta para um endereço local que nem é chamado (inv. 14).
 */
@SpringBootTest(classes = AplicacaoWorker.class)
@DisplayName("Subida do app-worker com a composição real (E4-S07)")
class WorkerConfigSubidaTest {

    static final String SCHEMA = "worker_subida";
    static final String KEK_BASE64 = Base64.getEncoder().encodeToString(new byte[32]);

    @DynamicPropertySource
    static void propriedades(DynamicPropertyRegistry r) {
        propriedadesBase().forEach((k, v) -> r.add(k, () -> v));
    }

    /** Postgres migrado com o login sem superuser + bucket novo no SeaweedFS; tudo como o ambiente daria. */
    static Map<String, String> propriedadesBase() {
        UsuarioAppCatalogo.garantirPapeis();
        DataSource ds = PostgresTestBase.dataSourceNoSchema(SCHEMA);
        Migracoes.aplicar(ds);
        UsuarioAppCatalogo.jdbi(Jdbi.create(ds), SCHEMA);
        String url = ((PGSimpleDataSource) PostgresTestBase.dataSource()).getUrl();
        url += (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA;

        var s3 = SeaweedFsTestBase.novoCliente();
        Map<String, String> p = new LinkedHashMap<>();
        p.put("fiscal.postgres.url", url);
        p.put("fiscal.postgres.usuario", "catalogo_jdbi_teste");
        p.put("fiscal.postgres.senha", "catalogo_jdbi_teste");
        p.put("fiscal.s3.endpoint", SeaweedFsTestBase.endpoint().toString());
        p.put("fiscal.s3.regiao", "us-east-1");
        p.put("fiscal.s3.bucket", SeaweedFsTestBase.novoBucket(s3));
        p.put("fiscal.s3.access-key", SeaweedFsTestBase.ACCESS_KEY);
        p.put("fiscal.s3.secret-key", SeaweedFsTestBase.SECRET_KEY);
        p.put("fiscal.cofre.kek-id", "kek-teste");
        p.put("fiscal.cofre.kek-base64", KEK_BASE64);
        p.put("fiscal.nfe.ambientes.homologacao.ligado", "true");
        p.put("fiscal.nfe.ambientes.homologacao.distribuicao-url", "https://localhost:1/distribuicao");
        p.put("fiscal.worker.agendamento.ligado", "false");
        return p;
    }

    @Autowired
    ApplicationContext ctx;

    @Test
    @DisplayName("o contexto sobe com Jdbi, S3, cofre local, mTLS, fábrica de adapters, relay e laço")
    void contextoSobeComAComposicaoReal() {
        assertThat(ctx.getBean(Jdbi.class)).isNotNull();
        assertThat(ctx.getBean(BlobStore.class)).isInstanceOf(S3BlobStore.class);
        assertThat(ctx.getBean(CofreDeCertificados.class)).isInstanceOf(CofreLocal.class);
        assertThat(ctx.getBean(CacheSslContext.class)).isNotNull();
        assertThat(ctx.getBean(FornecedorTransporteMtls.class)).isNotNull();
        assertThat(ctx.getBean(RelayOutbox.class)).isNotNull();
        assertThat(ctx.getBean(RoteadorOutbox.class)).isNotNull();
        assertThat(ctx.getBean(ColetaAutenticada.class)).isNotNull();
        assertThat(ctx.getBean(LacoWorker.class)).isNotNull();
        assertThat(ctx.getBeansOfType(AgendamentoWorker.class)).isEmpty();
    }

    @Test
    @DisplayName("a fábrica cria um NfeNacionalAdapter novo por coleta, só no ambiente ligado (DA-91)")
    void fabricaCriaAdapterNovoSoNoAmbienteLigado() {
        FabricaAdapterColeta fabrica = ctx.getBean(FabricaAdapterColeta.class);
        FonteId fonte = new FonteId("NFE_AN");

        Optional<SourceAdapter> a = fabrica.criar(fonte, Ambiente.HOMOLOGACAO);
        Optional<SourceAdapter> b = fabrica.criar(fonte, Ambiente.HOMOLOGACAO);

        assertThat(a).containsInstanceOf(NfeNacionalAdapter.class);
        assertThat(b).containsInstanceOf(NfeNacionalAdapter.class);
        assertThat(a.get()).isNotSameAs(b.get());
        assertThat(fabrica.criar(fonte, Ambiente.PRODUCAO)).isEmpty();
        assertThat(fabrica.criar(new FonteId("CTE_AN"), Ambiente.HOMOLOGACAO)).isEmpty();
    }

    @Test
    @DisplayName("sem KEK no ambiente, a subida falha com mensagem que nomeia a variável")
    void semKekASubidaFalha() {
        Map<String, String> p = propriedadesBase();
        p.remove("fiscal.cofre.kek-id");
        p.remove("fiscal.cofre.kek-base64");

        assertThatThrownBy(() -> subir(p))
                .satisfies(e -> assertThat(mensagens(e)).anyMatch(m -> m.contains("FISCAL_COFRE_KEK")));
    }

    @Test
    @DisplayName("KEK inválida impede a subida e a mensagem não traz o valor (inv. 13)")
    void kekInvalidaNaoVazaNaMensagem() {
        String invalida = Base64.getEncoder().encodeToString("kek-curta-secreta".getBytes());
        Map<String, String> p = propriedadesBase();
        p.put("fiscal.cofre.kek-base64", invalida);

        assertThatThrownBy(() -> subir(p))
                .satisfies(e -> {
                    assertThat(mensagens(e)).anyMatch(m -> m.contains("FISCAL_COFRE_KEK_BASE64"));
                    assertThat(mensagens(e)).noneMatch(m -> m.contains(invalida));
                    assertThat(mensagens(e)).noneMatch(m -> m.contains("kek-curta-secreta"));
                });
    }

    @Test
    @DisplayName("application.yml lista só variáveis de ambiente: sem segredo, sem URL e sem migração na subida")
    void applicationYmlSoTemVariaveis() throws IOException {
        String yml = Files.readString(Path.of("src/main/resources/application.yml"));

        assertThat(yml).contains("${FISCAL_POSTGRES_URL", "${FISCAL_S3_ENDPOINT", "${FISCAL_COFRE_KEK_ID",
                "${FISCAL_COFRE_KEK_BASE64");
        assertThat(yml).doesNotContain("http://", "https://", "jdbc:", "flyway");
        assertThat(yml).doesNotContainPattern("(?im)^\\s*(senha|secret-key|kek-base64):\\s*[^$\\s]");
    }

    private static void subir(Map<String, String> propriedades) {
        List<String> args = new ArrayList<>();
        propriedades.forEach((k, v) -> args.add("--" + k + "=" + v));
        try (var c = new SpringApplicationBuilder(AplicacaoWorker.class).run(args.toArray(String[]::new))) {
            // subiu: o teste falha na asserção do assertThatThrownBy
        }
    }

    private static List<String> mensagens(Throwable e) {
        List<String> ms = new ArrayList<>();
        for (Throwable t = e; t != null; t = t.getCause()) {
            ms.add(String.valueOf(t.getMessage()));
        }
        return ms;
    }
}
