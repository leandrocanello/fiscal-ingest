package br.com.doc.ingest.api.ingestao;

import br.com.doc.ingest.adapter.fake.BlobStoreEmMemoria;
import br.com.doc.ingest.domain.blob.Sha256;
import br.com.doc.ingest.domain.push.AutenticadorIngestao;
import br.com.doc.ingest.domain.push.NovoRecebimento;
import br.com.doc.ingest.domain.push.OrigemAutenticada;
import br.com.doc.ingest.domain.push.RecebimentoRegistrado;
import br.com.doc.ingest.domain.push.Recebimentos;
import br.com.doc.ingest.domain.usecase.ReceberArquivoUseCase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.web.servlet.MockMvc;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Caminho feliz do {@code POST /v1/ingestao/arquivos} (§6.4; DA-75), com portas fakes. */
@WebMvcTest(IngestaoController.class)
class IngestaoControllerTest {

    static final String TOKEN = "fia_tokenDeTesteSinteticoNaoReal0123456789abcdef";
    static final OrigemAutenticada ORIGEM = OrigemAutenticada.agente(7L, 3L);
    static final byte[] XML = "<nfeProc versao=\"4.00\"/>".getBytes(StandardCharsets.UTF_8);

    @Autowired
    MockMvc mvc;

    @Autowired
    RecebimentosFake recebimentos;

    @BeforeEach
    void limpar() {
        recebimentos.limpar();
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

    private org.springframework.test.web.servlet.ResultActions enviar(byte[] corpo, String tipo) throws Exception {
        return mvc.perform(post("/v1/ingestao/arquivos")
                .header("Authorization", "Bearer " + TOKEN)
                .contentType(tipo)
                .content(corpo));
    }

    @TestConfiguration
    static class Fakes {

        @Bean
        RecebimentosFake recebimentosFake() {
            return new RecebimentosFake();
        }

        @Bean
        ReceberArquivoUseCase receberArquivoUseCase(RecebimentosFake recebimentos) {
            Clock clock = Clock.fixed(Instant.parse("2026-12-10T12:00:00Z"), ZoneOffset.UTC);
            return new ReceberArquivoUseCase(new BlobStoreEmMemoria(), recebimentos, clock);
        }

        @Bean
        AutenticadorIngestao autenticadorIngestao() {
            return token -> Arrays.equals(token, TOKEN.toCharArray()) ? Optional.of(ORIGEM) : Optional.empty();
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
