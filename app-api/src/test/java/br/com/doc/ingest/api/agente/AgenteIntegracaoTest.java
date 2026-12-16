package br.com.doc.ingest.api.agente;

import br.com.doc.ingest.adapter.fake.BlobStoreEmMemoria;
import br.com.doc.ingest.api.ingestao.BancoIngestaoTeste;
import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.catalogo.Confianca;
import br.com.doc.ingest.domain.catalogo.Direcao;
import br.com.doc.ingest.domain.catalogo.MetadadosDocumento;
import br.com.doc.ingest.domain.catalogo.OrigemArquivo;
import br.com.doc.ingest.domain.catalogo.ProvenienciaInformada;
import br.com.doc.ingest.domain.catalogo.RegistroArquivo;
import br.com.doc.ingest.domain.catalogo.SituacaoDocumento;
import br.com.doc.ingest.domain.catalogo.TipoArquivo;
import br.com.doc.ingest.domain.catalogo.VinculoEmpresa;
import br.com.doc.ingest.domain.model.ChaveAcesso;
import br.com.doc.ingest.domain.model.FixturesFiscais;
import br.com.doc.ingest.domain.push.AtorAgente;
import br.com.doc.ingest.domain.push.CodigoEmitido;
import br.com.doc.ingest.domain.usecase.EmitirCodigoAtivacaoUseCase;
import br.com.doc.ingest.domain.usecase.RevogarAgenteUseCase;
import br.com.doc.ingest.infra.postgres.JdbiCatalogo;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Ciclo de vida do agente de ponta a ponta (E5-S09): composição real do app-api ({@code AgenteConfig},
 * {@code IngestaoConfig}) com Postgres do Testcontainers (login sem superuser, RLS valendo) e blob store em
 * memória. Emite o código pelo caso de uso, ativa, consulta as chaves pendentes, envia um arquivo e revoga.
 * Nada chama rede externa (inv. 14).
 */
@SpringBootTest(properties = "agente.validade-codigo=PT2H")
@AutoConfigureMockMvc
class AgenteIntegracaoTest {

    static final BancoIngestaoTeste BANCO = BancoIngestaoTeste.novo("api_agente_integracao");

    /** Sintéticos: CNPJ com DV válido, sem dado real. */
    static final String CNPJ = "11222333000181";

    static final byte[] NFE_PROC = ("""
            <?xml version="1.0" encoding="UTF-8"?>
            <nfeProc xmlns="http://www.portalfiscal.inf.br/nfe" versao="4.00"><NFe><infNFe versao="4.00"><ide>\
            <mod>55</mod><serie>1</serie><nNF>2</nNF></ide><emit><CNPJ>11222333000181</CNPJ></emit></infNFe></NFe>\
            <protNFe versao="4.00"><infProt><cStat>100</cStat></infProt></protNFe></nfeProc>""")
            .getBytes(StandardCharsets.UTF_8);

    static final MetadadosDocumento VAZIO = new MetadadosDocumento(Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());

    @DynamicPropertySource
    static void banco(DynamicPropertyRegistry registro) {
        BANCO.registrar(registro);
    }

    @TestConfiguration
    static class BlobEmMemoria {
        @Bean
        BlobStore blobStore() {
            return new BlobStoreEmMemoria();
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    EmitirCodigoAtivacaoUseCase emitir;

    @Autowired
    RevogarAgenteUseCase revogar;

    final ObjectMapper json = new ObjectMapper();

    long tenant;
    long empresa;
    ChaveAcesso chave;

    @BeforeEach
    void provisionar() {
        tenant = BANCO.novoTenant();
        empresa = BANCO.admin.withHandle(h -> h.createUpdate("insert into empresa "
                        + "(tenant_id, cnpj, raiz_cnpj, razao_social, tipo, ambiente) "
                        + "values (:t, :c, substr(:c, 1, 8), 'x', 'EMPRESA', 'PRODUCAO')")
                .bind("t", tenant).bind("c", CNPJ).executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
        chave = new ChaveAcesso(FixturesFiscais.chave("352601" + CNPJ + "55" + "001000000777" + "1" + "00000001"));
        semearSoChave();
    }

    /** Evento de saída que o AN devolve à emitente, sem o XML da nota: vira {@code SO_CHAVE} (ADR-032). */
    private void semearSoChave() {
        long nsu = BANCO.admin.withHandle(h -> h.createUpdate("insert into ledger_nsu "
                        + "(fonte, cnpj_consultado, ambiente, nsu, status, recebido_em) "
                        + "values ('nfe-an', :c, 'PRODUCAO', :n, 'EVENTO', now())")
                .bind("c", CNPJ).bind("n", tenant).executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
        String sha = String.format("%064x", tenant);
        Instant agora = Instant.now();
        new JdbiCatalogo(BANCO.app, Clock.systemUTC()).registrar(new RegistroArquivo(tenant, chave, VAZIO,
                SituacaoDocumento.SO_CHAVE, TipoArquivo.EVENTO, Optional.of("110110"), Optional.of(1),
                new BlobRef("doc/" + sha, sha), List.of(new VinculoEmpresa(empresa, Direcao.SAIDA)),
                new ProvenienciaInformada(OrigemArquivo.DFE_AN, Confianca.OFICIAL, Optional.of(nsu),
                        Optional.empty(), agora)));
    }

    private String codigoEmTexto(CodigoEmitido emitido) {
        char[] c = emitido.codigo().codigo();
        try {
            return new String(c);
        } finally {
            Arrays.fill(c, '\0');
        }
    }

    private ResultActions ativar(String codigo) throws Exception {
        return mvc.perform(post("/v1/agente/ativacao").contentType("application/json")
                .content(json.writeValueAsString(java.util.Map.of(
                        "codigo", codigo, "nome", "servidor-erp", "so", "windows", "versao", "0.1.0"))));
    }

    private ResultActions chavesPendentes(String token) throws Exception {
        return mvc.perform(get("/v1/agente/empresas/" + CNPJ + "/chaves-saida-pendentes")
                .header("Authorization", "Bearer " + token));
    }

    private ResultActions ingerir(String token) throws Exception {
        return mvc.perform(post("/v1/ingestao/arquivos").header("Authorization", "Bearer " + token)
                .contentType("application/xml").content(NFE_PROC));
    }

    @Test
    void validadeDoCodigoVemDaConfiguracao() {
        Instant antes = Instant.now();
        CodigoEmitido emitido = emitir.emitir(tenant, "agente", Set.of(empresa), AtorAgente.OPERADOR);

        assertThat(Duration.between(antes, emitido.expiraEm()))
                .isBetween(Duration.ofHours(2), Duration.ofHours(2).plusMinutes(1));
    }

    @Test
    void cicloAtivacaoConsultaIngestaoERevogacao() throws Exception {
        // 1. o tenant emite o código pelo caso de uso (DA-114)
        CodigoEmitido emitido = emitir.emitir(tenant, "agente", Set.of(empresa), AtorAgente.OPERADOR);
        String codigo = codigoEmTexto(emitido);

        // 2. o agente troca o código pelo token próprio
        String corpo = ativar(codigo).andExpect(status().isCreated())
                .andExpect(jsonPath("$.agente_id").value(emitido.agenteId()))
                .andExpect(jsonPath("$.empresas[0].cnpj").value(CNPJ))
                .andReturn().getResponse().getContentAsString();
        JsonNode resposta = json.readTree(corpo);
        String token = resposta.path("token").asText();
        assertThat(token).isNotBlank();

        // 3. com o token, a chave SO_CHAVE semeada aparece para a busca dirigida
        chavesPendentes(token).andExpect(status().isOk())
                .andExpect(jsonPath("$.itens.length()").value(1))
                .andExpect(jsonPath("$.itens[0].chave").value(chave.valor()))
                .andExpect(jsonPath("$.itens[0].situacao").value("SO_CHAVE"))
                .andExpect(jsonPath("$.proximo_apos").doesNotExist());

        // 4. o mesmo token envia arquivos pela porta push
        ingerir(token).andExpect(status().isAccepted());

        // 5. revogou, parou no próximo request (inv. 12 por analogia)
        assertThat(revogar.revogar(tenant, emitido.agenteId(), AtorAgente.OPERADOR)).isTrue();
        revogacaoCortaIngestaoEConsultaNoProximoRequest(token);

        // 6. o código já foi usado: não reativa
        ativar(codigo).andExpect(status().isUnauthorized());

        List<String> eventos = BANCO.admin.withHandle(h -> h.createQuery(
                        "select tipo || '/' || ator from agente_evento where agente_id = :a order by id")
                .bind("a", emitido.agenteId()).mapTo(String.class).list());
        assertThat(eventos).containsExactly("CODIGO_EMITIDO/OPERADOR", "ATIVADO/AGENTE", "REVOGADO/OPERADOR");
    }

    private void revogacaoCortaIngestaoEConsultaNoProximoRequest(String token) throws Exception {
        chavesPendentes(token).andExpect(status().isUnauthorized());
        ingerir(token).andExpect(status().isUnauthorized());
    }

    @Test
    void agenteRevogadoAntesDeAtivarNaoAtiva() throws Exception {
        CodigoEmitido emitido = emitir.emitir(tenant, "agente", Set.of(empresa), AtorAgente.OPERADOR);
        assertThat(revogar.revogar(tenant, emitido.agenteId(), AtorAgente.OPERADOR)).isTrue();

        ativar(codigoEmTexto(emitido)).andExpect(status().isUnauthorized());
    }
}
