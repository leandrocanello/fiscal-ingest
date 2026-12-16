package br.com.doc.ingest.api.agente;

import br.com.doc.ingest.domain.catalogo.ChaveSaidaSemXml;
import br.com.doc.ingest.domain.catalogo.PaginaChavesSaida;
import br.com.doc.ingest.domain.catalogo.SituacaoDocumento;
import br.com.doc.ingest.domain.model.ChaveAcesso;
import br.com.doc.ingest.domain.push.AutenticadorIngestao;
import br.com.doc.ingest.domain.push.CodigoAtivacao;
import br.com.doc.ingest.domain.usecase.AtivarAgenteUseCase;
import br.com.doc.ingest.domain.usecase.ListarChavesPendentesUseCase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Contrato dos dois paths do agente (E5-S09; §15 item 8): o {@code api-contract/openapi.yaml} tem de bater com o
 * que {@link AtivacaoController} e {@link ChavesPendentesController} respondem — códigos, cabeçalhos
 * ({@code Cache-Control}, {@code Retry-After}, {@code WWW-Authenticate}), tipos de conteúdo e campos em
 * snake_case, inclusive dos itens e do problem+json (RFC 9457). Molde do {@code IngestaoContratoTest}.
 */
@WebMvcTest({AtivacaoController.class, ChavesPendentesController.class})
class AgenteContratoTest {

    static final Path CONTRATO = Path.of("..", "api-contract", "openapi.yaml");
    static final String ATIVACAO = "/v1/agente/ativacao";
    static final String CHAVES = "/v1/agente/empresas/{cnpj}/chaves-saida-pendentes";

    static Map<String, Object> raiz;
    static Map<String, Object> opAtivacao;
    static Map<String, Object> opChaves;

    @Autowired
    MockMvc mvc;

    @Autowired
    AtivacaoControllerTest.AtivacoesFake ativacoes;

    @Autowired
    ChavesPendentesControllerTest.Fakes fakes;

    final ObjectMapper json = new ObjectMapper();
    String codigo;

    @BeforeAll
    @SuppressWarnings("unchecked")
    static void lerContrato() throws Exception {
        assertThat(CONTRATO).as("api-contract/openapi.yaml").exists();
        try (InputStream in = Files.newInputStream(CONTRATO)) {
            raiz = new Yaml().load(in);
        }
        Map<String, Object> paths = (Map<String, Object>) raiz.get("paths");
        opAtivacao = mapa(mapa(paths, ATIVACAO), "post");
        opChaves = mapa(mapa(paths, CHAVES), "get");
    }

    @BeforeEach
    void reiniciar() {
        CodigoAtivacao gerado = CodigoAtivacao.gerar(new SecureRandom());
        codigo = new String(gerado.codigo());
        ativacoes.reiniciar(gerado.hash());
        fakes.reiniciar();
    }

    // ---------- POST /v1/agente/ativacao ----------

    @Test
    void ativacaoNaoExigeBearerEConsultaExige() {
        assertThat(opAtivacao.get("security")).as("ativação: o código é a credencial")
                .satisfiesAnyOf(s -> assertThat(s).isNull(), s -> assertThat(s).isEqualTo(List.of()));
        assertThat(opChaves.get("security")).isEqualTo(List.of(Map.of("tokenAgente", List.of())));
    }

    @Test
    void codigosDocumentadosSaoExatamenteOsDosControllers() {
        assertThat(mapa(opAtivacao, "responses").keySet())
                .containsExactlyInAnyOrder("201", "400", "401", "415", "503");
        assertThat(mapa(opChaves, "responses").keySet())
                .containsExactlyInAnyOrder("200", "400", "401", "404", "503");
    }

    @Test
    @SuppressWarnings("unchecked")
    void corpoDaAtivacaoEJsonComOsQuatroCamposEOsLimites() {
        Map<String, Object> conteudo = mapa(mapa(opAtivacao, "requestBody"), "content");
        assertThat(conteudo.keySet()).containsExactly("application/json");
        Map<String, Object> esquema = resolver(mapa(mapa(conteudo, "application/json"), "schema"));
        assertThat((List<String>) esquema.get("required"))
                .containsExactlyInAnyOrder("codigo", "nome", "so", "versao");
        Map<String, Object> props = mapa(esquema, "properties");
        assertThat(mapa(props, "codigo")).containsEntry("maxLength", AtivacaoController.MAX_CODIGO);
        assertThat(mapa(props, "nome")).containsEntry("maxLength", 100);
        assertThat(mapa(props, "so")).containsEntry("maxLength", 64);
        assertThat(mapa(props, "versao")).containsEntry("maxLength", 64);
    }

    @Test
    void respostasDaAtivacaoBatemComOContrato() throws Exception {
        conferir(opAtivacao, "201", ativar(corpo(codigo, "Servidor ERP", "windows", "1.0.0")));
        conferir(opAtivacao, "401", ativar(corpo(codigo, "a", "b", "c")));
        conferir(opAtivacao, "400", ativar("{"));
        conferir(opAtivacao, "415", mvc.perform(post(ATIVACAO).contentType("text/plain")
                .content(corpo(codigo, "a", "b", "c"))).andReturn().getResponse());
        ativacoes.falhar = true;
        conferir(opAtivacao, "503", ativar(corpo(codigo, "a", "b", "c")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void empresasDaAtivacaoTemSoCnpj() throws Exception {
        MockHttpServletResponse r = ativar(corpo(codigo, "a", "b", "c"));
        Map<String, Object> esquema = esquemaDe(opAtivacao, "201");
        Map<String, Object> empresas = mapa(mapa(esquema, "properties"), "empresas");
        Map<String, Object> item = resolver(mapa(empresas, "items"));
        JsonNode primeira = json.readTree(r.getContentAsString(StandardCharsets.UTF_8)).get("empresas").get(0);
        assertThat(nomes(primeira)).isEqualTo(new HashSet<>((List<String>) item.get("required")))
                .isEqualTo(mapa(item, "properties").keySet());
    }

    // ---------- GET /v1/agente/empresas/{cnpj}/chaves-saida-pendentes ----------

    @Test
    @SuppressWarnings("unchecked")
    void parametrosDaConsultaDocumentados() {
        Map<String, Map<String, Object>> porNome = new HashMap<>();
        for (Map<String, Object> p : (List<Map<String, Object>>) opChaves.get("parameters")) {
            Map<String, Object> resolvido = resolver(p);
            porNome.put((String) resolvido.get("name"), resolvido);
        }
        assertThat(porNome.keySet()).containsExactlyInAnyOrder("cnpj", "apos", "limite");
        assertThat(porNome.get("cnpj")).containsEntry("in", "path").containsEntry("required", true);
        assertThat(porNome.get("apos")).containsEntry("in", "query").containsEntry("required", false);
        assertThat(mapa(porNome.get("apos"), "schema")).containsEntry("minimum", 1);
        assertThat(porNome.get("limite")).containsEntry("in", "query").containsEntry("required", false);
        assertThat(mapa(porNome.get("limite"), "schema"))
                .containsEntry("minimum", 1)
                .containsEntry("maximum", PaginaChavesSaida.LIMITE_MAXIMO)
                .containsEntry("default", ChavesPendentesController.LIMITE_PADRAO);
    }

    @Test
    void respostasDaConsultaBatemComOContrato() throws Exception {
        fakes.pagina = new PaginaChavesSaida(List.of(item()), Optional.of(11L));
        conferir(opChaves, "200", consultar(ChavesPendentesControllerTest.CNPJ,
                ChavesPendentesControllerTest.TOKEN_AGENTE));
        conferir(opChaves, "400", mvc.perform(pedido(ChavesPendentesControllerTest.CNPJ,
                ChavesPendentesControllerTest.TOKEN_AGENTE).param("limite", "0")).andReturn().getResponse());
        conferir(opChaves, "401", consultar(ChavesPendentesControllerTest.CNPJ, "fia_desconhecido"));
        conferir(opChaves, "404", consultar(ChavesPendentesControllerTest.OUTRO_CNPJ,
                ChavesPendentesControllerTest.TOKEN_AGENTE));
        fakes.falharAutenticacao = true;
        conferir(opChaves, "503", consultar(ChavesPendentesControllerTest.CNPJ,
                ChavesPendentesControllerTest.TOKEN_AGENTE));
    }

    @Test
    void itemDaConsultaBateCampoACampoComOContrato() throws Exception {
        fakes.pagina = new PaginaChavesSaida(List.of(item()), Optional.empty());
        MockHttpServletResponse r = consultar(ChavesPendentesControllerTest.CNPJ,
                ChavesPendentesControllerTest.TOKEN_AGENTE);
        Map<String, Object> itens = mapa(mapa(esquemaDe(opChaves, "200"), "properties"), "itens");
        Map<String, Object> item = resolver(mapa(itens, "items"));
        assertThat(item).containsEntry("additionalProperties", false);
        JsonNode primeiro = json.readTree(r.getContentAsString(StandardCharsets.UTF_8)).get("itens").get(0);
        assertThat(nomes(primeiro)).isEqualTo(mapa(item, "properties").keySet());
        assertThat(primeiro.get("chave").asText()).matches((String) mapa(mapa(item, "properties"), "chave")
                .get("pattern"));
    }

    // ---------- conferência genérica ----------

    private void conferir(Map<String, Object> operacao, String codigo, MockHttpServletResponse resposta)
            throws Exception {
        assertThat(String.valueOf(resposta.getStatus())).as("status").isEqualTo(codigo);
        Map<String, Object> doc = resolver(mapa(mapa(operacao, "responses"), codigo));

        for (String nome : mapaOuVazio(doc, "headers").keySet()) {
            assertThat(resposta.getHeader(nome)).as("cabeçalho %s em %s", nome, codigo).isNotNull();
        }

        Map<String, Object> conteudo = mapa(doc, "content");
        assertThat(conteudo).as("um tipo de conteúdo por resposta (%s)", codigo).hasSize(1);
        String tipo = conteudo.keySet().iterator().next();
        assertThat(resposta.getContentType()).as("content-type em %s", codigo).isNotNull();
        assertThat(MediaType.parseMediaType(resposta.getContentType()).isCompatibleWith(MediaType.parseMediaType(tipo)))
                .as("content-type %s em %s", resposta.getContentType(), codigo).isTrue();

        Map<String, Object> esquema = resolver(mapa(mapa(conteudo, tipo), "schema"));
        JsonNode corpo = json.readTree(resposta.getContentAsString(StandardCharsets.UTF_8));
        Set<String> campos = nomes(corpo);
        @SuppressWarnings("unchecked")
        List<String> obrigatorios = (List<String>) esquema.get("required");
        assertThat(campos).as("campos obrigatórios em %s", codigo).containsAll(obrigatorios);
        assertThat(mapa(esquema, "properties").keySet()).as("campos não documentados em %s", codigo)
                .containsAll(campos);
        if (corpo.path("status").isInt()) {
            assertThat(String.valueOf(corpo.path("status").asInt())).as("status no problem+json").isEqualTo(codigo);
        }
    }

    private Map<String, Object> esquemaDe(Map<String, Object> operacao, String codigo) {
        Map<String, Object> doc = resolver(mapa(mapa(operacao, "responses"), codigo));
        Map<String, Object> conteudo = mapa(doc, "content");
        return resolver(mapa(mapa(conteudo, conteudo.keySet().iterator().next()), "schema"));
    }

    private MockHttpServletResponse ativar(String corpo) throws Exception {
        return mvc.perform(post(ATIVACAO).contentType("application/json").content(corpo)).andReturn().getResponse();
    }

    private MockHttpServletResponse consultar(String cnpj, String token) throws Exception {
        return mvc.perform(pedido(cnpj, token)).andReturn().getResponse();
    }

    private static MockHttpServletRequestBuilder pedido(String cnpj, String token) {
        return get("/v1/agente/empresas/" + cnpj + "/chaves-saida-pendentes")
                .header("Authorization", "Bearer " + token);
    }

    private static String corpo(String codigo, String nome, String so, String versao) {
        return "{\"codigo\":\"" + codigo + "\",\"nome\":\"" + nome + "\",\"so\":\"" + so + "\",\"versao\":\""
                + versao + "\"}";
    }

    private static ChaveSaidaSemXml item() {
        return ChaveSaidaSemXml.daChave(11L, new ChaveAcesso(ChavesPendentesControllerTest.CHAVE),
                SituacaoDocumento.SO_CHAVE, ChavesPendentesControllerTest.DESDE, false);
    }

    private static Set<String> nomes(JsonNode no) {
        Set<String> nomes = new HashSet<>();
        for (Iterator<String> it = no.fieldNames(); it.hasNext(); ) {
            nomes.add(it.next());
        }
        return nomes;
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

    @TestConfiguration
    static class Configuracao {

        @Bean
        AtivacaoControllerTest.AtivacoesFake ativacoesFake() {
            return new AtivacaoControllerTest.AtivacoesFake();
        }

        @Bean
        AtivarAgenteUseCase ativarAgenteUseCase(AtivacaoControllerTest.AtivacoesFake ativacoes) {
            Clock clock = Clock.fixed(Instant.parse("2026-12-16T12:00:00Z"), ZoneOffset.UTC);
            return new AtivarAgenteUseCase(ativacoes, new SecureRandom(), clock);
        }

        @Bean
        ChavesPendentesControllerTest.Fakes fakes() {
            return new ChavesPendentesControllerTest.Fakes();
        }

        @Bean
        AutenticadorIngestao autenticadorIngestao(ChavesPendentesControllerTest.Fakes fakes) {
            return fakes::autenticar;
        }

        @Bean
        ListarChavesPendentesUseCase listarChavesPendentesUseCase(ChavesPendentesControllerTest.Fakes fakes) {
            return new ListarChavesPendentesUseCase(fakes, fakes);
        }
    }
}
