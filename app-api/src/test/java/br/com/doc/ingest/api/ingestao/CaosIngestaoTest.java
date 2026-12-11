package br.com.doc.ingest.api.ingestao;

import br.com.doc.ingest.adapter.fake.BlobStoreEmMemoria;
import br.com.doc.ingest.domain.blob.BlobIndisponivelException;
import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.blob.Sha256;
import br.com.doc.ingest.domain.push.FalhaRecebimentoException;
import br.com.doc.ingest.domain.push.NovoRecebimento;
import br.com.doc.ingest.domain.push.Recebimentos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Caos da porta push (inv. 5, §15 item 7): falha no blob store → 503 e nada registrado; queda do Postgres
 * depois de gravar o blob → 5xx, e o reenvio do mesmo arquivo é aceito com uma linha só e o mesmo blob.
 */
@SpringBootTest
@AutoConfigureMockMvc
class CaosIngestaoTest {

    static final BancoIngestaoTeste BANCO = BancoIngestaoTeste.novo("api_ingestao_caos");

    @DynamicPropertySource
    static void banco(DynamicPropertyRegistry registro) {
        BANCO.registrar(registro);
    }

    /** Blob store em memória que pode falhar e registra as chaves gravadas. */
    static final class BlobStoreControlavel implements BlobStore {
        final BlobStoreEmMemoria real = new BlobStoreEmMemoria();
        final List<String> chavesGravadas = new CopyOnWriteArrayList<>();
        volatile boolean falhar;

        @Override
        public BlobRef gravar(String chave, byte[] conteudo, String sha256) {
            if (falhar) {
                throw new BlobIndisponivelException(new BlobRef(chave, sha256));
            }
            BlobRef ref = real.gravar(chave, conteudo, sha256);
            chavesGravadas.add(chave);
            return ref;
        }

        @Override
        public Optional<byte[]> ler(BlobRef ref) {
            return real.ler(ref);
        }
    }

    @TestConfiguration
    static class Blobs {
        @Bean
        BlobStoreControlavel blobStore() {
            return new BlobStoreControlavel();
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    BlobStoreControlavel blobs;

    @MockitoSpyBean
    Recebimentos recebimentos;

    long tenant;
    String token;

    @BeforeEach
    void provisionar() {
        blobs.falhar = false;
        blobs.chavesGravadas.clear();
        tenant = BANCO.novoTenant();
        token = BANCO.novoAgenteAtivo(tenant);
    }

    private static byte[] xml(String id) {
        return ("<nfeProc xmlns=\"http://www.portalfiscal.inf.br/nfe\" versao=\"4.00\"><!-- " + id + " --></nfeProc>")
                .getBytes(StandardCharsets.UTF_8);
    }

    private ResultActions enviar(byte[] corpo) throws Exception {
        return mvc.perform(post("/v1/ingestao/arquivos")
                .header("Authorization", "Bearer " + token)
                .contentType("application/octet-stream")
                .content(corpo));
    }

    @Test
    void blobStoreQueFalhaDa503ENenhumaLinha() throws Exception {
        byte[] corpo = xml("blob-fora");
        String sha = Sha256.hex(corpo);
        blobs.falhar = true;

        enviar(corpo).andExpect(status().isServiceUnavailable()).andExpect(header().exists("Retry-After"));

        assertThat(BANCO.recebimentosCom(tenant, sha)).isZero();
        assertThat(BANCO.mensagensPushCom(tenant, sha)).isZero();
    }

    @Test
    void quedaEntreBlobERegistroReenvioAceitaSemDuplicar() throws Exception {
        byte[] corpo = xml("postgres-cai");
        String sha = Sha256.hex(corpo);
        doThrow(new FalhaRecebimentoException("08006")).doCallRealMethod()
                .when(recebimentos).registrar(any(NovoRecebimento.class));

        enviar(corpo).andExpect(status().is5xxServerError());

        assertThat(BANCO.recebimentosCom(tenant, sha)).isZero();
        assertThat(blobs.chavesGravadas).hasSize(1);

        enviar(corpo).andExpect(status().isAccepted());

        assertThat(BANCO.recebimentosCom(tenant, sha)).isEqualTo(1);
        assertThat(BANCO.mensagensPushCom(tenant, sha)).isEqualTo(1);
        assertThat(blobs.chavesGravadas).hasSize(2).containsOnly(blobs.chavesGravadas.get(0));
        String chave = BANCO.chaveDoBlob(tenant, sha);
        assertThat(chave).isEqualTo(blobs.chavesGravadas.get(0));
        assertThat(blobs.ler(new BlobRef(chave, sha))).hasValueSatisfying(b -> assertThat(b).isEqualTo(corpo));
    }
}
