package br.com.doc.ingest.api.agente;

import br.com.doc.ingest.domain.catalogo.ChaveSaidaSemXml;
import br.com.doc.ingest.domain.catalogo.ConsultaChavesSaidaSemXml;
import br.com.doc.ingest.domain.catalogo.PaginaChavesSaida;
import br.com.doc.ingest.domain.catalogo.SituacaoDocumento;
import br.com.doc.ingest.domain.model.ChaveAcesso;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.push.AutenticadorIngestao;
import br.com.doc.ingest.domain.push.CanalRecebimento;
import br.com.doc.ingest.domain.push.EmpresasDoAgente;
import br.com.doc.ingest.domain.push.FalhaAutenticacaoException;
import br.com.doc.ingest.domain.push.OrigemAutenticada;
import br.com.doc.ingest.domain.usecase.ListarChavesPendentesUseCase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code GET /v1/agente/empresas/{cnpj}/chaves-saida-pendentes} (DA-112) com fakes: Bearer do agente resolvido
 * por argumento do handler; CNPJ inválido ou fora do agente dá o mesmo 404; só metadado da chave (inv. 3, 9, 13).
 */
@WebMvcTest(ChavesPendentesController.class)
class ChavesPendentesControllerTest {

    static final String CNPJ = "11222333000181";
    static final String OUTRO_CNPJ = "44555666000181";
    static final String TOKEN_AGENTE = "fia_agente";
    static final String TOKEN_UPLOAD = "fia_upload";
    static final String CHAVE = "35261211222333000181550010000001231000000010";
    static final Instant DESDE = Instant.parse("2026-12-01T10:00:00Z");

    @Autowired
    MockMvc mvc;

    @Autowired
    Fakes fakes;

    final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void reiniciar() {
        fakes.reiniciar();
    }

    @Test
    void bearerValidoDa200ComItensEmSnakeCaseEProximoApos() throws Exception {
        fakes.pagina = new PaginaChavesSaida(List.of(item(11L)), Optional.of(11L));

        consultar(CNPJ, TOKEN_AGENTE)
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.itens[0].chave").value(CHAVE))
                .andExpect(jsonPath("$.itens[0].modelo").value("55"))
                .andExpect(jsonPath("$.itens[0].serie").value(1))
                .andExpect(jsonPath("$.itens[0].numero").value(123))
                .andExpect(jsonPath("$.itens[0].situacao").value("SO_CHAVE"))
                .andExpect(jsonPath("$.itens[0].conhecida_desde").value("2026-12-01T10:00:00Z"))
                .andExpect(jsonPath("$.itens[0].xml_so_declarado").value(false))
                .andExpect(jsonPath("$.proximo_apos").value(11));

        assertThat(fakes.consultas).containsExactly("7/300/Optional.empty/100");
    }

    @Test
    void ultimaPaginaNaoTemProximoApos() throws Exception {
        consultar(CNPJ, TOKEN_AGENTE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itens").isEmpty())
                .andExpect(jsonPath("$.proximo_apos").doesNotExist());
    }

    @Test
    void aposELimiteSaoRepassados() throws Exception {
        mvc.perform(pedido(CNPJ, TOKEN_AGENTE).param("apos", "10").param("limite", "500"))
                .andExpect(status().isOk());

        assertThat(fakes.consultas).containsExactly("7/300/Optional[10]/500");
    }

    @ParameterizedTest
    @ValueSource(strings = {"limite=0", "limite=501", "limite=x", "apos=abc", "apos=-1", "apos=0"})
    void parametroForaDaFaixaOuNaoNumericoDa400SemEcoar(String parametro) throws Exception {
        String[] kv = parametro.split("=");
        String corpo = mvc.perform(pedido(CNPJ, TOKEN_AGENTE).param(kv[0], kv[1]))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(400))
                .andReturn().getResponse().getContentAsString();

        assertThat(corpo).doesNotContain("abc").doesNotContain("501");
        assertThat(fakes.consultas).isEmpty();
    }

    @Test
    void semTokenTokenDesconhecidoOuRevogadoDa401ComWwwAuthenticate() throws Exception {
        List<String> corpos = new ArrayList<>();
        corpos.add(mvc.perform(get(caminho(CNPJ)))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andReturn().getResponse().getContentAsString());
        corpos.add(consultar(CNPJ, "fia_desconhecido_ou_revogado")
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andReturn().getResponse().getContentAsString());
        corpos.add(mvc.perform(get(caminho(CNPJ)).header("Authorization", "Basic abc"))
                .andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString());
        corpos.add(consultar(CNPJ, TOKEN_UPLOAD)
                .andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString());

        assertThat(corpos).allSatisfy(c -> assertThat(c).isEqualTo(corpos.getFirst()));
        assertThat(corpos.getFirst()).doesNotContain("fia_");
        assertThat(fakes.consultas).isEmpty();
    }

    @Test
    void falhaAutenticacaoDa503ComRetryAfter() throws Exception {
        fakes.falharAutenticacao = true;

        consultar(CNPJ, TOKEN_AGENTE)
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().exists("Retry-After"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(503));
    }

    @Test
    void cnpjDeOutraEmpresaDa404IgualAoInexistente() throws Exception {
        String foraDoAgente = consultar(OUTRO_CNPJ, TOKEN_AGENTE)
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andReturn().getResponse().getContentAsString();
        String invalido = consultar("11222333000199", TOKEN_AGENTE)
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();
        String lixo = consultar("nao-e-cnpj", TOKEN_AGENTE)
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();

        assertThat(foraDoAgente).isEqualTo(invalido).isEqualTo(lixo)
                .doesNotContain(OUTRO_CNPJ).doesNotContain("11222333000199").doesNotContain("nao-e-cnpj");
        assertThat(fakes.consultas).isEmpty();
    }

    @Test
    void respostaSoTemMetadadoDaChave() throws Exception {
        fakes.pagina = new PaginaChavesSaida(List.of(item(11L)), Optional.empty());

        String corpo = consultar(CNPJ, TOKEN_AGENTE).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        JsonNode raiz = json.readTree(corpo);
        assertThat(nomes(raiz)).containsExactlyInAnyOrder("itens");
        assertThat(nomes(raiz.get("itens").get(0))).containsExactlyInAnyOrder(
                "chave", "modelo", "serie", "numero", "situacao", "conhecida_desde", "xml_so_declarado");
        assertThat(corpo).doesNotContain("blob").doesNotContain("destinat").doesNotContain("<")
                .doesNotContain("documento_id");
    }

    private static Set<String> nomes(JsonNode no) {
        Set<String> nomes = new HashSet<>();
        no.fieldNames().forEachRemaining(nomes::add);
        return nomes;
    }

    private static ChaveSaidaSemXml item(long documentoId) {
        return ChaveSaidaSemXml.daChave(documentoId, new ChaveAcesso(CHAVE), SituacaoDocumento.SO_CHAVE, DESDE, false);
    }

    private ResultActions consultar(String cnpj, String token) throws Exception {
        return mvc.perform(pedido(cnpj, token));
    }

    private static MockHttpServletRequestBuilder pedido(String cnpj, String token) {
        return get(caminho(cnpj)).header("Authorization", "Bearer " + token);
    }

    private static String caminho(String cnpj) {
        return "/v1/agente/empresas/" + cnpj + "/chaves-saida-pendentes";
    }

    @TestConfiguration
    static class Configuracao {

        @Bean
        Fakes fakes() {
            return new Fakes();
        }

        @Bean
        AutenticadorIngestao autenticadorIngestao(Fakes fakes) {
            return fakes::autenticar;
        }

        @Bean
        ListarChavesPendentesUseCase listarChavesPendentesUseCase(Fakes fakes) {
            return new ListarChavesPendentesUseCase(fakes, fakes);
        }
    }

    /** Autenticador, vínculo agente→empresa e consulta do catálogo em memória. */
    static final class Fakes implements EmpresasDoAgente, ConsultaChavesSaidaSemXml {
        volatile boolean falharAutenticacao;
        volatile PaginaChavesSaida pagina;
        final List<String> consultas = new ArrayList<>();

        synchronized void reiniciar() {
            falharAutenticacao = false;
            pagina = new PaginaChavesSaida(List.of(), Optional.empty());
            consultas.clear();
        }

        Optional<OrigemAutenticada> autenticar(char[] token) {
            if (falharAutenticacao) {
                throw new FalhaAutenticacaoException("BANCO_FORA");
            }
            String t = new String(token);
            if (t.equals(TOKEN_AGENTE)) {
                return Optional.of(OrigemAutenticada.agente(7L, 42L));
            }
            if (t.equals(TOKEN_UPLOAD)) {
                return Optional.of(new OrigemAutenticada(7L, CanalRecebimento.UPLOAD, null));
            }
            return Optional.empty();
        }

        @Override
        public Optional<Long> empresaDoAgente(long tenantId, long agenteId, Cnpj cnpj) {
            return tenantId == 7L && agenteId == 42L && cnpj.valor().equals(CNPJ) ? Optional.of(300L) : Optional.empty();
        }

        @Override
        public synchronized PaginaChavesSaida listar(long tenantId, long empresaId, Optional<Long> apos, int limite) {
            consultas.add(tenantId + "/" + empresaId + "/" + apos + "/" + limite);
            return pagina;
        }

        @Override
        public long contar(long tenantId, long empresaId) {
            throw new UnsupportedOperationException();
        }
    }
}
