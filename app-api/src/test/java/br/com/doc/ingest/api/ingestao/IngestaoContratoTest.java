package br.com.doc.ingest.api.ingestao;

import br.com.doc.ingest.domain.blob.Sha256;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Contrato mínimo de {@code POST /v1/ingestao/arquivos}: o {@code api-contract/openapi.yaml} (fonte para o agente
 * Go e para integradores, §19) tem de bater com o que o controller responde — códigos, cabeçalhos, tipos de
 * conteúdo e campos dos corpos (sucesso e problem+json, RFC 9457).
 */
@WebMvcTest(IngestaoController.class)
@Import(IngestaoControllerTest.Fakes.class)
@TestPropertySource(properties = "ingestao.limite-bytes=" + IngestaoControllerTest.LIMITE)
class IngestaoContratoTest {

    static final Path CONTRATO = Path.of("..", "api-contract", "openapi.yaml");
    static final String CAMINHO = "/v1/ingestao/arquivos";
    static final byte[] XML = IngestaoControllerTest.XML;

    static Map<String, Object> raiz;
    static Map<String, Object> operacao;

    @Autowired
    MockMvc mvc;

    @Autowired
    IngestaoControllerTest.RecebimentosFake recebimentos;

    @Autowired
    IngestaoControllerTest.BlobStoreControlavel blobs;

    final ObjectMapper json = new ObjectMapper();

    @BeforeAll
    @SuppressWarnings("unchecked")
    static void lerContrato() throws Exception {
        assertThat(CONTRATO).as("api-contract/openapi.yaml").exists();
        try (InputStream in = Files.newInputStream(CONTRATO)) {
            raiz = new Yaml().load(in);
        }
        Map<String, Object> paths = (Map<String, Object>) raiz.get("paths");
        operacao = (Map<String, Object>) ((Map<String, Object>) paths.get(CAMINHO)).get("post");
    }

    @BeforeEach
    void limpar() {
        recebimentos.limpar();
        blobs.falhar = false;
    }

    @Test
    void contratoEOpenApi3ComSegurancaBearer() {
        assertThat(String.valueOf(raiz.get("openapi"))).startsWith("3.");
        Map<String, Object> esquema = mapa(mapa(mapa(raiz, "components"), "securitySchemes"), "tokenAgente");
        assertThat(esquema).containsEntry("type", "http").containsEntry("scheme", "bearer");
        assertThat(operacao.get("security")).isEqualTo(List.of(Map.of("tokenAgente", List.of())));
    }

    @Test
    void codigosDocumentadosSaoExatamenteOsDoController() {
        assertThat(respostas().keySet()).containsExactlyInAnyOrder("200", "202", "400", "401", "413", "415", "503");
    }

    @Test
    void tiposDeConteudoDoCorpoSaoOsAceitos() {
        Map<String, Object> conteudo = mapa(mapa(operacao, "requestBody"), "content");
        assertThat(conteudo.keySet())
                .containsExactlyInAnyOrder("application/octet-stream", "application/xml", "application/zip");
    }

    @Test
    @SuppressWarnings("unchecked")
    void cabecalhosOpcionaisDocumentados() {
        List<Map<String, Object>> parametros = (List<Map<String, Object>>) operacao.get("parameters");
        Set<String> nomes = new HashSet<>();
        for (Map<String, Object> p : parametros) {
            Map<String, Object> resolvido = resolver(p);
            assertThat(resolvido).containsEntry("in", "header").containsEntry("required", false);
            nomes.add((String) resolvido.get("name"));
        }
        assertThat(nomes).containsExactlyInAnyOrder("X-Nome-Original", "X-Caminho-Origem", "X-Conteudo-Sha256");
    }

    @Test
    void respostas202E200BatemComOContrato() throws Exception {
        MockHttpServletResponse r202 = mvc.perform(comToken(XML, "application/xml")).andReturn().getResponse();
        conferir("202", r202);
        MockHttpServletResponse r200 = mvc.perform(comToken(XML, "application/xml")).andReturn().getResponse();
        conferir("200", r200);
    }

    @Test
    void respostasDeErroBatemComOContrato() throws Exception {
        conferir("401", mvc.perform(post(CAMINHO).contentType("application/xml").content(XML))
                .andReturn().getResponse());
        conferir("400", mvc.perform(comToken(XML, "application/xml").header("X-Conteudo-Sha256", "0".repeat(64)))
                .andReturn().getResponse());
        conferir("413", mvc.perform(comToken(new byte[(int) IngestaoControllerTest.LIMITE + 1],
                "application/octet-stream")).andReturn().getResponse());
        conferir("415", mvc.perform(comToken(XML, "text/plain")).andReturn().getResponse());
        blobs.falhar = true;
        conferir("503", mvc.perform(comToken(XML, "application/xml")).andReturn().getResponse());
    }

    @Test
    void exemploDoSha256NoContratoEhHexMinusculo() {
        Map<String, Object> sha = mapa(mapa(mapa(esquemas(), "RespostaRecebimento"), "properties"), "sha256");
        assertThat((String) sha.get("pattern")).isEqualTo("^[0-9a-f]{64}$");
        assertThat(Sha256.hex(XML)).matches((String) sha.get("pattern"));
    }

    // ---------- conferência genérica ----------

    private void conferir(String codigo, MockHttpServletResponse resposta) throws Exception {
        assertThat(String.valueOf(resposta.getStatus())).as("status").isEqualTo(codigo);
        Map<String, Object> doc = resolver(mapa(respostas(), codigo));

        Map<String, Object> cabecalhos = mapaOuVazio(doc, "headers");
        for (String nome : cabecalhos.keySet()) {
            assertThat(resposta.getHeader(nome)).as("cabeçalho %s em %s", nome, codigo).isNotNull();
        }

        Map<String, Object> conteudo = mapa(doc, "content");
        assertThat(conteudo).as("um tipo de conteúdo por resposta (%s)", codigo).hasSize(1);
        String tipo = conteudo.keySet().iterator().next();
        assertThat(MediaType.parseMediaType(resposta.getContentType()).isCompatibleWith(MediaType.parseMediaType(tipo)))
                .as("content-type %s em %s", resposta.getContentType(), codigo).isTrue();

        Map<String, Object> esquema = resolver(mapa(mapa(conteudo, tipo), "schema"));
        JsonNode corpo = json.readTree(resposta.getContentAsString(StandardCharsets.UTF_8));
        Set<String> campos = new HashSet<>();
        for (Iterator<String> it = corpo.fieldNames(); it.hasNext(); ) {
            campos.add(it.next());
        }
        @SuppressWarnings("unchecked")
        List<String> obrigatorios = (List<String>) esquema.get("required");
        assertThat(campos).as("campos obrigatórios em %s", codigo).containsAll(obrigatorios);
        assertThat(mapa(esquema, "properties").keySet()).as("campos não documentados em %s", codigo)
                .containsAll(campos);
        if (corpo.path("status").isInt()) {
            assertThat(String.valueOf(corpo.path("status").asInt())).as("status no problem+json").isEqualTo(codigo);
        }
    }

    private MockHttpServletRequestBuilder comToken(byte[] corpo, String tipo) {
        return post(CAMINHO).header("Authorization", "Bearer " + IngestaoControllerTest.TOKEN)
                .contentType(tipo).content(corpo);
    }

    private static Map<String, Object> respostas() {
        return mapa(operacao, "responses");
    }

    private static Map<String, Object> esquemas() {
        return mapa(mapa(raiz, "components"), "schemas");
    }

    /** Segue um {@code $ref} local ({@code #/components/...}); devolve o próprio mapa se não houver. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> resolver(Map<String, Object> no) {
        Object ref = no.get("$ref");
        if (ref == null) {
            return no;
        }
        Map<String, Object> atual = raiz;
        for (String parte : ((String) ref).substring(2).split("/")) {
            atual = (Map<String, Object>) atual.get(parte);
            assertThat(atual).as("$ref %s", ref).isNotNull();
        }
        return resolver(atual);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapa(Map<String, Object> pai, String chave) {
        Object valor = pai.get(chave);
        assertThat(valor).as("chave '%s' no contrato", chave).isInstanceOf(Map.class);
        return (Map<String, Object>) valor;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapaOuVazio(Map<String, Object> pai, String chave) {
        Object valor = pai.get(chave);
        return valor == null ? Map.of() : (Map<String, Object>) valor;
    }
}
