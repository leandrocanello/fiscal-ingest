package br.com.doc.ingest.api.agente;

import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.push.AgentePendente;
import br.com.doc.ingest.domain.push.AtivacaoRegistrada;
import br.com.doc.ingest.domain.push.AtivacoesAgente;
import br.com.doc.ingest.domain.push.AtorAgente;
import br.com.doc.ingest.domain.push.AutenticadorIngestao;
import br.com.doc.ingest.domain.push.CodigoAtivacao;
import br.com.doc.ingest.domain.push.CredencialAgente;
import br.com.doc.ingest.domain.push.DadosAgente;
import br.com.doc.ingest.domain.push.FalhaAtivacaoException;
import br.com.doc.ingest.domain.usecase.AtivarAgenteUseCase;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code POST /v1/agente/ativacao} (§10.4; DA-112, DA-113) com a porta fake: o código é a credencial (sem
 * Bearer); código inválido, expirado ou usado dá o mesmo 401; nada do código ou do token vaza em resposta de
 * erro nem em log (inv. 9 e 13).
 */
@WebMvcTest(AtivacaoController.class)
class AtivacaoControllerTest {

    static final String CNPJ = "11222333000181";

    @Autowired
    MockMvc mvc;

    @Autowired
    AtivacoesFake ativacoes;

    ListAppender<ILoggingEvent> logs;
    String codigo;

    @BeforeEach
    void preparar() {
        CodigoAtivacao gerado = CodigoAtivacao.gerar(new SecureRandom());
        codigo = new String(gerado.codigo());
        ativacoes.reiniciar(gerado.hash());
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
    void codigoValidoDa201ComAgenteTokenEEmpresasSemCache() throws Exception {
        MvcResult r = ativar(corpo(codigo, "Servidor ERP", "windows", "1.0.0"))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.agente_id").value(42))
                .andExpect(jsonPath("$.token").isString())
                .andExpect(jsonPath("$.empresas[0].cnpj").value(CNPJ))
                .andReturn();

        String token = com.jayway.jsonpath.JsonPath.read(r.getResponse().getContentAsString(), "$.token");
        assertThat(token).startsWith(CredencialAgente.PREFIXO);
        assertThat(ativacoes.credencialHashes).containsExactly(CredencialAgente.hashDe(token.toCharArray()));
        assertThat(ativacoes.dados).containsExactly(new DadosAgente("Servidor ERP", "windows", "1.0.0"));
    }

    @Test
    void codigoEmMinusculasESemHifenTambemAtiva() throws Exception {
        ativar(corpo(codigo.replace("-", "").toLowerCase(), "a", "linux", "1"))
                .andExpect(status().isCreated());
    }

    @Test
    void codigoInvalidoExpiradoOuUsadoDaOMesmo401() throws Exception {
        String formatoInvalido = ativar(corpo("nao-e-um-codigo", "a", "b", "c"))
                .andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString();
        String desconhecido = ativar(corpo(new String(CodigoAtivacao.gerar(new SecureRandom()).codigo()),
                "a", "b", "c"))
                .andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString();
        ativar(corpo(codigo, "a", "b", "c")).andExpect(status().isCreated());
        MvcResult usado = ativar(corpo(codigo, "a", "b", "c"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(401))
                .andReturn();

        assertThat(formatoInvalido).isEqualTo(desconhecido).isEqualTo(usado.getResponse().getContentAsString());
        assertThat(usado.getResponse().getHeader("WWW-Authenticate")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{",
            "null",
            "[]",
            "{\"nome\":\"a\",\"so\":\"b\",\"versao\":\"c\"}",
            "{\"codigo\":\"X\",\"so\":\"b\",\"versao\":\"c\"}",
            "{\"codigo\":\"X\",\"nome\":\"a\",\"versao\":\"c\"}",
            "{\"codigo\":\"X\",\"nome\":\"a\",\"so\":\"b\"}",
            "{\"codigo\":\"X\",\"nome\":\"  \",\"so\":\"b\",\"versao\":\"c\"}"
    })
    void jsonMalformadoOuCampoFaltandoDa400(String json) throws Exception {
        String c = json.replace("\"X\"", "\"" + codigo + "\"");
        ativar(c)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(400));
        assertThat(ativacoes.credencialHashes).isEmpty();
    }

    @Test
    void corpoAcimaDoLimiteOuCamposLongosDa400() throws Exception {
        List<String> respostas = new ArrayList<>();
        respostas.add(ativar(corpo(codigo, "n".repeat(101), "b", "c"))
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString());
        respostas.add(ativar(corpo(codigo, "a", "s".repeat(65), "c"))
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString());
        respostas.add(ativar(corpo(codigo, "a", "b", "v".repeat(65)))
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString());
        respostas.add(ativar(corpo(codigo + "-" + "A".repeat(80), "a", "b", "c"))
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString());
        String grande = "{\"codigo\":\"" + codigo + "\",\"nome\":\"a\",\"so\":\"b\",\"versao\":\"c\",\"x\":\""
                + "y".repeat(4096) + "\"}";
        respostas.add(ativar(grande)
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString());

        assertThat(respostas).allSatisfy(r -> assertThat(r).isEqualTo(respostas.getFirst()));
        assertThat(ativacoes.credencialHashes).isEmpty();
    }

    @Test
    void exatamenteNoLimiteDe4KiBEAceito() throws Exception {
        String base = "{\"codigo\":\"" + codigo + "\",\"nome\":\"a\",\"so\":\"b\",\"versao\":\"c\",\"x\":\"\"}";
        String noLimite = base.replace("\"x\":\"\"", "\"x\":\"" + "y".repeat(AtivacaoController.LIMITE_BYTES
                - base.length()) + "\"");
        assertThat(noLimite).hasSize(AtivacaoController.LIMITE_BYTES);
        ativar(noLimite).andExpect(status().isCreated());
    }

    @Test
    void tipoDeConteudoQueNaoEJsonDa415() throws Exception {
        mvc.perform(post("/v1/agente/ativacao").contentType("text/plain").content(corpo(codigo, "a", "b", "c")))
                .andExpect(status().isUnsupportedMediaType());
        assertThat(ativacoes.credencialHashes).isEmpty();
    }

    @Test
    void falhaDoBancoDa503ComRetryAfter() throws Exception {
        ativacoes.falhar = true;
        ativar(corpo(codigo, "a", "b", "c"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().exists("Retry-After"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(503));
    }

    @Test
    void naoPassaPeloFiltroDeIngestao() throws Exception {
        // sem Authorization: a ativação não exige Bearer (o código é a credencial)
        ativar(corpo(codigo, "a", "b", "c")).andExpect(status().isCreated());
    }

    @Test
    void nemTokenNemCodigoAparecemEmLogOuErro() throws Exception {
        List<String> textos = new ArrayList<>();
        String token = com.jayway.jsonpath.JsonPath.read(ativar(corpo(codigo, "a", "b", "c"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.token");

        CodigoAtivacao outro = CodigoAtivacao.gerar(new SecureRandom());
        String outroCodigo = new String(outro.codigo());
        ativacoes.reiniciar(outro.hash());
        textos.add(ativar(corpo(outroCodigo, "n".repeat(101), "b", "c"))
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString());
        textos.add(ativar("{\"codigo\":\"" + outroCodigo + "\",")
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString());
        ativacoes.falhar = true;
        textos.add(ativar(corpo(outroCodigo, "a", "b", "c"))
                .andExpect(status().isServiceUnavailable()).andReturn().getResponse().getContentAsString());
        ativacoes.falhar = false;
        textos.add(ativar(corpo(codigo, "a", "b", "c"))
                .andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString());

        for (ILoggingEvent e : logs.list) {
            textos.add(e.getFormattedMessage());
            if (e.getThrowableProxy() != null) {
                textos.add(ThrowableProxyUtil.asString(e.getThrowableProxy()));
            }
        }
        String tudo = String.join("\n", textos);
        assertThat(tudo)
                .doesNotContain(token)
                .doesNotContain(codigo)
                .doesNotContain(codigo.replace("-", ""))
                .doesNotContain(outroCodigo)
                .doesNotContain(outroCodigo.replace("-", ""));
    }

    private ResultActions ativar(String json) throws Exception {
        return mvc.perform(post("/v1/agente/ativacao").contentType("application/json").content(json));
    }

    private static String corpo(String codigo, String nome, String so, String versao) {
        return "{\"codigo\":\"" + codigo + "\",\"nome\":\"" + nome + "\",\"so\":\"" + so + "\",\"versao\":\""
                + versao + "\"}";
    }

    @TestConfiguration
    static class Fakes {

        @Bean
        AtivacoesFake ativacoesFake() {
            return new AtivacoesFake();
        }

        @Bean
        AtivarAgenteUseCase ativarAgenteUseCase(AtivacoesFake ativacoes) {
            Clock clock = Clock.fixed(Instant.parse("2026-12-16T12:00:00Z"), ZoneOffset.UTC);
            return new AtivarAgenteUseCase(ativacoes, new SecureRandom(), clock);
        }

        /** O filtro de ingestão é um {@code @Component} e entra no slice; nega tudo. */
        @Bean
        AutenticadorIngestao autenticadorIngestao() {
            return token -> Optional.empty();
        }
    }

    /** Porta fake: aceita um único código (pelo hash) uma vez; pode ser posta para falhar como banco fora. */
    static final class AtivacoesFake implements AtivacoesAgente {
        volatile String codigoHashValido;
        volatile boolean usado;
        volatile boolean falhar;
        final List<String> credencialHashes = new ArrayList<>();
        final List<DadosAgente> dados = new ArrayList<>();

        synchronized void reiniciar(String codigoHash) {
            codigoHashValido = codigoHash;
            usado = false;
            falhar = false;
            credencialHashes.clear();
            dados.clear();
        }

        @Override
        public long emitir(AgentePendente pendente) {
            throw new UnsupportedOperationException();
        }

        @Override
        public synchronized Optional<AtivacaoRegistrada> ativar(String codigoHash, String credencialHash,
                                                                DadosAgente d, Instant agora) {
            if (falhar) {
                throw new FalhaAtivacaoException("BANCO_FORA");
            }
            if (usado || !codigoHash.equals(codigoHashValido)) {
                return Optional.empty();
            }
            usado = true;
            credencialHashes.add(credencialHash);
            dados.add(d);
            return Optional.of(new AtivacaoRegistrada(7L, 42L, List.of(new Cnpj(CNPJ))));
        }

        @Override
        public boolean revogar(long tenantId, long agenteId, AtorAgente ator, Instant agora) {
            throw new UnsupportedOperationException();
        }
    }
}
