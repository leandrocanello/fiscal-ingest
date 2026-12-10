package br.com.doc.ingest.api.ingestao;

import br.com.doc.ingest.adapter.fake.BlobStoreEmMemoria;
import br.com.doc.ingest.domain.blob.BlobIndisponivelException;
import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.blob.Sha256;
import br.com.doc.ingest.domain.push.AutenticadorIngestao;
import br.com.doc.ingest.domain.push.NovoRecebimento;
import br.com.doc.ingest.domain.push.OrigemAutenticada;
import br.com.doc.ingest.domain.push.RecebimentoRegistrado;
import br.com.doc.ingest.domain.push.Recebimentos;
import br.com.doc.ingest.domain.usecase.ReceberArquivoUseCase;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.slf4j.LoggerFactory;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code POST /v1/ingestao/arquivos} (§6.4; DA-75) com portas fakes: caminho feliz e erros em problem+json
 * (RFC 9457), sem ecoar token, corpo ou caminho de origem (inv. 9 e 13). O limite do corpo é reduzido a
 * {@value #LIMITE} bytes para o teste; o padrão de 50 MiB está em {@code PropriedadesIngestaoTest}.
 */
@WebMvcTest(IngestaoController.class)
@TestPropertySource(properties = "ingestao.limite-bytes=" + IngestaoControllerTest.LIMITE)
class IngestaoControllerTest {

    static final long LIMITE = 1024;

    static final String TOKEN = "fia_tokenDeTesteSinteticoNaoReal0123456789abcdef";
    static final OrigemAutenticada ORIGEM = OrigemAutenticada.agente(7L, 3L);
    static final byte[] XML = "<nfeProc versao=\"4.00\"/>".getBytes(StandardCharsets.UTF_8);

    @Autowired
    MockMvc mvc;

    @Autowired
    RecebimentosFake recebimentos;

    @Autowired
    BlobStoreControlavel blobs;

    ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void limpar() {
        recebimentos.limpar();
        blobs.falhar = false;
        logs = new ListAppender<>();
        logs.start();
        raiz().addAppender(logs);
    }

    @AfterEach
    void soltarLogs() {
        raiz().detachAppender(logs);
    }

    private static Logger raiz() {
        return (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    }

    @Test
    void primeiroEnvioDa202ComIdSha256EStatusELocation() throws Exception {
        String sha = Sha256.hex(XML);

        mvc.perform(post("/v1/ingestao/arquivos")
                        .header("Authorization", "Bearer " + TOKEN)
                        .contentType("application/octet-stream")
                        .content(XML))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", "/v1/ingestao/arquivos/1"))
                .andExpect(jsonPath("$.recebimento_id").value(1))
                .andExpect(jsonPath("$.sha256").value(sha))
                .andExpect(jsonPath("$.status").value("RECEBIDO"));

        assertThat(recebimentos.pedidos).singleElement().satisfies(p -> {
            assertThat(p.tenantId()).isEqualTo(7L);
            assertThat(p.agenteId()).isEqualTo(3L);
            assertThat(p.blob().sha256()).isEqualTo(sha);
            assertThat(p.tamanho()).isEqualTo(XML.length);
        });
    }

    @Test
    void reenvioDoMesmoCorpoDa200ComCorpoIdentico() throws Exception {
        MvcResult primeiro = enviar(XML, "application/xml").andExpect(status().isAccepted()).andReturn();
        MvcResult segundo = enviar(XML, "application/xml").andExpect(status().isOk())
                .andExpect(header().string("Location", "/v1/ingestao/arquivos/1"))
                .andReturn();

        assertThat(segundo.getResponse().getContentAsString())
                .isEqualTo(primeiro.getResponse().getContentAsString());
        assertThat(recebimentos.porSha).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"application/octet-stream", "application/xml", "application/zip"})
    void aceitaOsTresTiposDeConteudo(String tipo) throws Exception {
        enviar(XML, tipo).andExpect(status().isAccepted());
    }

    @Test
    void cabecalhosPercentEncodedChegamDecodificados() throws Exception {
        mvc.perform(post("/v1/ingestao/arquivos")
                        .header("Authorization", "Bearer " + TOKEN)
                        .header("X-Nome-Original", "Nota%20n%C2%BA%201+2.xml")
                        .header("X-Caminho-Origem", "D%3A%5CERP%5CXML%5Cs%C3%A3o%20paulo")
                        .contentType("application/octet-stream")
                        .content(XML))
                .andExpect(status().isAccepted());

        NovoRecebimento p = recebimentos.pedidos.getFirst();
        // RFC 3986: "+" é literal (não é espaço como no form-urlencoded).
        assertThat(p.nomeOriginal()).isEqualTo("Nota nº 1+2.xml");
        assertThat(p.caminhoOrigem()).isEqualTo("D:\\ERP\\XML\\são paulo");
    }

    @Test
    void semCabecalhosOpcionaisNomeECaminhoFicamNulos() throws Exception {
        enviar(XML, "application/octet-stream").andExpect(status().isAccepted());

        NovoRecebimento p = recebimentos.pedidos.getFirst();
        assertThat(p.nomeOriginal()).isNull();
        assertThat(p.caminhoOrigem()).isNull();
    }

    @Test
    void sha256DeclaradoCorretoEAceito() throws Exception {
        mvc.perform(post("/v1/ingestao/arquivos")
                        .header("Authorization", "Bearer " + TOKEN)
                        .header("X-Conteudo-Sha256", Sha256.hex(XML).toUpperCase())
                        .contentType("application/octet-stream")
                        .content(XML))
                .andExpect(status().isAccepted());
    }

    // ---------- erros (problem+json) ----------

    @Test
    void semCredencialDa401() throws Exception {
        mvc.perform(post("/v1/ingestao/arquivos").contentType("application/octet-stream").content(XML))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").exists());
        assertThat(recebimentos.pedidos).isEmpty();
    }

    @Test
    void tokenInvalidoDa401() throws Exception {
        mvc.perform(post("/v1/ingestao/arquivos")
                        .header("Authorization", "Bearer fia_outroTokenQueNaoExiste")
                        .contentType("application/octet-stream").content(XML))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        assertThat(recebimentos.pedidos).isEmpty();
    }

    @Test
    void acimaDoLimiteDa413() throws Exception {
        enviar(new byte[(int) LIMITE + 1], "application/octet-stream")
                .andExpect(status().isPayloadTooLarge())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(413));
        assertThat(recebimentos.pedidos).isEmpty();
    }

    @Test
    void exatamenteNoLimiteEAceito() throws Exception {
        enviar(new byte[(int) LIMITE], "application/octet-stream").andExpect(status().isAccepted());
    }

    @Test
    void tipoDeConteudoForaDaListaDa415() throws Exception {
        enviar(XML, "text/plain")
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(415));
        assertThat(recebimentos.pedidos).isEmpty();
    }

    @Test
    void sha256DivergenteDa400() throws Exception {
        mvc.perform(post("/v1/ingestao/arquivos")
                        .header("Authorization", "Bearer " + TOKEN)
                        .header("X-Conteudo-Sha256", "0".repeat(64))
                        .contentType("application/octet-stream")
                        .content(XML))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(400));
        assertThat(recebimentos.pedidos).isEmpty();
    }

    @Test
    void corpoVazioDa400() throws Exception {
        enviar(new byte[0], "application/octet-stream")
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        assertThat(recebimentos.pedidos).isEmpty();
    }

    @Test
    void blobIndisponivelDa503ComRetryAfter() throws Exception {
        blobs.falhar = true;
        enviar(XML, "application/octet-stream")
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().exists("Retry-After"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(503));
        assertThat(recebimentos.pedidos).isEmpty();
    }

    @Test
    void respostaDeErroNaoEcoaConteudoNemToken() throws Exception {
        String caminho = "D%3A%5CSEGREDO%5Ccliente-xpto";
        String corpoMarcado = "<nfeProc><xNome>FULANO-MARCADOR</xNome></nfeProc>";
        byte[] corpo = corpoMarcado.getBytes(StandardCharsets.UTF_8);
        byte[] grande = (corpoMarcado + " ".repeat((int) LIMITE)).getBytes(StandardCharsets.UTF_8);
        List<String> respostas = new ArrayList<>();

        respostas.add(mvc.perform(post("/v1/ingestao/arquivos")
                        .header("Authorization", "Bearer " + TOKEN + "x")
                        .header("X-Caminho-Origem", caminho)
                        .contentType("application/octet-stream").content(corpo))
                .andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString());
        respostas.add(comCaminho(caminho, grande, "application/octet-stream", null)
                .andExpect(status().isPayloadTooLarge()).andReturn().getResponse().getContentAsString());
        respostas.add(comCaminho(caminho, corpo, "text/plain", null)
                .andExpect(status().isUnsupportedMediaType()).andReturn().getResponse().getContentAsString());
        respostas.add(comCaminho(caminho, corpo, "application/xml", "f".repeat(64))
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString());
        blobs.falhar = true;
        respostas.add(comCaminho(caminho, corpo, "application/xml", null)
                .andExpect(status().isServiceUnavailable()).andReturn().getResponse().getContentAsString());

        List<String> textos = new ArrayList<>(respostas);
        for (ILoggingEvent e : logs.list) {
            textos.add(e.getFormattedMessage());
            if (e.getThrowableProxy() != null) {
                textos.add(ThrowableProxyUtil.asString(e.getThrowableProxy()));
            }
        }
        assertThat(String.join("\n", textos))
                .doesNotContain(TOKEN)
                .doesNotContain("FULANO-MARCADOR")
                .doesNotContain("SEGREDO")
                .doesNotContain(caminho);
    }

    private org.springframework.test.web.servlet.ResultActions comCaminho(String caminho, byte[] corpo, String tipo,
                                                                          String sha) throws Exception {
        var req = post("/v1/ingestao/arquivos")
                .header("Authorization", "Bearer " + TOKEN)
                .header("X-Caminho-Origem", caminho)
                .contentType(tipo)
                .content(corpo);
        if (sha != null) {
            req = req.header("X-Conteudo-Sha256", sha);
        }
        return mvc.perform(req);
    }

    private org.springframework.test.web.servlet.ResultActions enviar(byte[] corpo, String tipo) throws Exception {
        return mvc.perform(post("/v1/ingestao/arquivos")
                .header("Authorization", "Bearer " + TOKEN)
                .contentType(tipo)
                .content(corpo));
    }

    @TestConfiguration
    @EnableConfigurationProperties(PropriedadesIngestao.class)
    static class Fakes {

        @Bean
        BlobStoreControlavel blobStoreControlavel() {
            return new BlobStoreControlavel();
        }

        @Bean
        RecebimentosFake recebimentosFake() {
            return new RecebimentosFake();
        }

        @Bean
        ReceberArquivoUseCase receberArquivoUseCase(RecebimentosFake recebimentos, BlobStoreControlavel blobs) {
            Clock clock = Clock.fixed(Instant.parse("2026-12-10T12:00:00Z"), ZoneOffset.UTC);
            return new ReceberArquivoUseCase(blobs, recebimentos, clock);
        }

        @Bean
        AutenticadorIngestao autenticadorIngestao() {
            return token -> Arrays.equals(token, TOKEN.toCharArray()) ? Optional.of(ORIGEM) : Optional.empty();
        }
    }

    /** Blob store em memória que pode ser posto para falhar como indisponível. */
    static final class BlobStoreControlavel implements BlobStore {
        final BlobStoreEmMemoria delegado = new BlobStoreEmMemoria();
        volatile boolean falhar;

        @Override
        public BlobRef gravar(String chave, byte[] conteudo, String sha256) {
            if (falhar) {
                throw new BlobIndisponivelException(new BlobRef(chave, sha256));
            }
            return delegado.gravar(chave, conteudo, sha256);
        }

        @Override
        public Optional<byte[]> ler(BlobRef ref) {
            return delegado.ler(ref);
        }
    }

    static final class RecebimentosFake implements Recebimentos {
        final List<NovoRecebimento> pedidos = new ArrayList<>();
        final Map<String, RecebimentoRegistrado> porSha = new HashMap<>();
        long proximoId = 1;

        synchronized void limpar() {
            pedidos.clear();
            porSha.clear();
            proximoId = 1;
        }

        @Override
        public synchronized RecebimentoRegistrado registrar(NovoRecebimento p) {
            pedidos.add(p);
            RecebimentoRegistrado existente = porSha.get(p.blob().sha256());
            if (existente != null) {
                return new RecebimentoRegistrado(existente.id(), existente.tenantId(), existente.canal(),
                        existente.blob(), existente.tamanho(), existente.recebidoEm(), false);
            }
            RecebimentoRegistrado novo = new RecebimentoRegistrado(proximoId++, p.tenantId(), p.canal(),
                    p.blob(), p.tamanho(), p.recebidoEm(), true);
            porSha.put(p.blob().sha256(), novo);
            return novo;
        }
    }
}
