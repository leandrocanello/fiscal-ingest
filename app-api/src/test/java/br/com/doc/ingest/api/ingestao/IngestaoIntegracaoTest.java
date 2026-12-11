package br.com.doc.ingest.api.ingestao;

import br.com.doc.ingest.adapter.fake.BlobStoreEmMemoria;
import br.com.doc.ingest.domain.blob.BlobRef;
import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.blob.Sha256;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import br.com.doc.ingest.infra.postgres.JdbiResultadosRecebimento;
import br.com.doc.ingest.infra.postgres.TransacaoPorTenant;
import br.com.doc.ingest.push.LimitesPush;
import br.com.doc.ingest.worker.push.ProcessadorRecebimento;
import br.com.doc.ingest.worker.push.ResultadoProcessamentoPush;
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
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code POST /v1/ingestao/arquivos} de ponta a ponta (§6.4): composição real do app-api
 * ({@code IngestaoConfig}) com Postgres do Testcontainers (RLS valendo, login sem superuser) e blob store em
 * memória. Depois, o processor do app-worker lê a mensagem {@code push.recebidos} do outbox e rejeita o XXE.
 */
@SpringBootTest
@AutoConfigureMockMvc
class IngestaoIntegracaoTest {

    static final BancoIngestaoTeste BANCO = BancoIngestaoTeste.novo("api_ingestao_integracao");

    /** Sintético: CNPJ com DV válido, sem dado real. */
    static final byte[] NFE_PROC = ("""
            <?xml version="1.0" encoding="UTF-8"?>
            <nfeProc xmlns="http://www.portalfiscal.inf.br/nfe" versao="4.00"><NFe><infNFe versao="4.00"><ide>\
            <mod>55</mod><serie>1</serie><nNF>1</nNF></ide><emit><CNPJ>11222333000181</CNPJ></emit></infNFe></NFe>\
            <protNFe versao="4.00"><infProt><cStat>100</cStat></infProt></protNFe></nfeProc>""")
            .getBytes(StandardCharsets.UTF_8);

    static final byte[] XXE = ("""
            <?xml version="1.0"?>
            <!DOCTYPE nfeProc [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
            <nfeProc versao="4.00">&xxe;</nfeProc>""").getBytes(StandardCharsets.UTF_8);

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
    BlobStore blobs;

    long tenant;
    String token;

    @BeforeEach
    void provisionar() {
        tenant = BANCO.novoTenant();
        token = BANCO.novoAgenteAtivo(tenant);
    }

    private ResultActions enviar(byte[] corpo) throws Exception {
        return mvc.perform(post("/v1/ingestao/arquivos")
                .header("Authorization", "Bearer " + token)
                .contentType("application/xml")
                .content(corpo));
    }

    @Test
    void nfeProcSinteticoDa202GravaRecebimentoOutboxEBlob() throws Exception {
        String sha = Sha256.hex(NFE_PROC);

        enviar(NFE_PROC).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.sha256").value(sha))
                .andExpect(jsonPath("$.status").value("RECEBIDO"));

        assertThat(BANCO.recebimentosCom(tenant, sha)).isEqualTo(1);
        assertThat(BANCO.mensagensPushCom(tenant, sha)).isEqualTo(1);
        String chave = BANCO.chaveDoBlob(tenant, sha);
        assertThat(chave).startsWith("raw/push/" + tenant + "/").endsWith("/" + sha + ".bin");
        assertThat(blobs.ler(new BlobRef(chave, sha))).hasValueSatisfying(b -> assertThat(b).isEqualTo(NFE_PROC));
    }

    @Test
    void reenvioDoMesmoArquivoDa200EUmaLinhaSo() throws Exception {
        String sha = Sha256.hex(NFE_PROC);
        String primeiro = enviar(NFE_PROC).andReturn().getResponse().getContentAsString();

        String segundo = enviar(NFE_PROC).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(segundo).isEqualTo(primeiro);
        assertThat(BANCO.recebimentosCom(tenant, sha)).isEqualTo(1);
    }

    @Test
    void xxeDa202EDepoisDoProcessorFicaRejeitado() throws Exception {
        String sha = Sha256.hex(XXE);
        enviar(XXE).andExpect(status().isAccepted());

        Map<String, Object> linha = BANCO.admin.withHandle(h -> h.createQuery("""
                        select topico, chave, versao_schema, chave_idempotencia, payload::text as payload
                        from outbox where topico = 'push.recebidos' and payload->>'sha256' = :sha
                        """).bind("sha", sha).mapToMap().one());
        var mensagem = new MensagemOutbox((String) linha.get("topico"), (String) linha.get("chave"),
                ((Number) linha.get("versao_schema")).intValue(), (String) linha.get("chave_idempotencia"),
                (String) linha.get("payload"));
        var processador = new ProcessadorRecebimento(blobs,
                new JdbiResultadosRecebimento(new TransacaoPorTenant(BANCO.app)), LimitesPush.PADRAO,
                Clock.fixed(Instant.parse("2026-12-11T12:00:00Z"), ZoneOffset.UTC));

        ResultadoProcessamentoPush resultado = processador.processar(mensagem);

        assertThat(resultado).isEqualTo(new ResultadoProcessamentoPush.Rejeitado("XML_INSEGURO"));
        List<String> resultados = BANCO.admin.withHandle(h -> h.createQuery("""
                        select r.status || '/' || r.motivo from recebimento_resultado r
                        join recebimento rc on rc.id = r.recebimento_id where rc.sha256 = :sha
                        """).bind("sha", sha).mapTo(String.class).list());
        assertThat(resultados).containsExactly("REJEITADO/XML_INSEGURO");
    }

    @Test
    void tokenDeAgenteInexistenteDa401() throws Exception {
        mvc.perform(post("/v1/ingestao/arquivos")
                        .header("Authorization", "Bearer fia_naoExisteNoBanco")
                        .contentType("application/xml")
                        .content(NFE_PROC))
                .andExpect(status().isUnauthorized());
    }
}
