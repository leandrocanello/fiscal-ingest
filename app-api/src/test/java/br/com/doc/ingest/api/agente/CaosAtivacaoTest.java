package br.com.doc.ingest.api.agente;

import br.com.doc.ingest.adapter.fake.BlobStoreEmMemoria;
import br.com.doc.ingest.api.ingestao.BancoIngestaoTeste;
import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.push.AgentePendente;
import br.com.doc.ingest.domain.push.AtivacaoRegistrada;
import br.com.doc.ingest.domain.push.AtivacoesAgente;
import br.com.doc.ingest.domain.push.AtorAgente;
import br.com.doc.ingest.domain.push.CodigoEmitido;
import br.com.doc.ingest.domain.push.DadosAgente;
import br.com.doc.ingest.domain.push.FalhaAtivacaoException;
import br.com.doc.ingest.domain.usecase.EmitirCodigoAtivacaoUseCase;
import br.com.doc.ingest.infra.postgres.JdbiAtivacoesAgente;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Caos da ativação (CLAUDE.md §15 item 7): o banco cai na hora de ativar. A porta real (Postgres) fica atrás de
 * um decorador que lança na 1ª chamada; a resposta é 503, o agente continua {@code PENDENTE} e o mesmo código
 * ativa na nova tentativa, sem ter sido queimado.
 */
@SpringBootTest
@AutoConfigureMockMvc
class CaosAtivacaoTest {

    static final BancoIngestaoTeste BANCO = BancoIngestaoTeste.novo("api_agente_caos");
    static final String CNPJ = "11222333000181";
    static final AtomicBoolean FALHAR_PROXIMA = new AtomicBoolean();

    @DynamicPropertySource
    static void banco(DynamicPropertyRegistry registro) {
        BANCO.registrar(registro);
    }

    @TestConfiguration
    static class Config {
        @Bean
        BlobStore blobStore() {
            return new BlobStoreEmMemoria();
        }

        @Bean
        @Primary
        AtivacoesAgente ativacoesQueFalhamUmaVez(Jdbi jdbi, Clock relogio) {
            AtivacoesAgente real = new JdbiAtivacoesAgente(jdbi, relogio);
            return new AtivacoesAgente() {
                @Override
                public long emitir(AgentePendente pendente) {
                    return real.emitir(pendente);
                }

                @Override
                public Optional<AtivacaoRegistrada> ativar(String codigoHash, String credencialHash,
                                                           DadosAgente dados, Instant agora) {
                    if (FALHAR_PROXIMA.compareAndSet(true, false)) {
                        throw new FalhaAtivacaoException("BANCO_FORA");
                    }
                    return real.ativar(codigoHash, credencialHash, dados, agora);
                }

                @Override
                public boolean revogar(long tenantId, long agenteId, AtorAgente ator, Instant agora) {
                    return real.revogar(tenantId, agenteId, ator, agora);
                }
            };
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    EmitirCodigoAtivacaoUseCase emitir;

    final ObjectMapper json = new ObjectMapper();

    @Test
    void falhaDoBancoNaAtivacaoNaoQueimaOCodigo() throws Exception {
        long tenant = BANCO.novoTenant();
        long empresa = BANCO.admin.withHandle(h -> h.createUpdate("insert into empresa "
                        + "(tenant_id, cnpj, raiz_cnpj, razao_social, tipo, ambiente) "
                        + "values (:t, :c, substr(:c, 1, 8), 'x', 'EMPRESA', 'PRODUCAO')")
                .bind("t", tenant).bind("c", CNPJ).executeAndReturnGeneratedKeys("id").mapTo(Long.class).one());
        CodigoEmitido emitido = emitir.emitir(tenant, "agente", Set.of(empresa), AtorAgente.OPERADOR);
        char[] c = emitido.codigo().codigo();
        String codigo = new String(c);
        Arrays.fill(c, '\0');

        FALHAR_PROXIMA.set(true);
        ativar(codigo).andExpect(status().isServiceUnavailable()).andExpect(header().exists("Retry-After"));

        Map<String, Object> linha = BANCO.admin.withHandle(h -> h.createQuery("select status, credencial_hash, "
                        + "codigo_ativacao_hash from agente where id = :id")
                .bind("id", emitido.agenteId()).mapToMap().one());
        assertThat(linha.get("status")).isEqualTo("PENDENTE");
        assertThat(linha.get("credencial_hash")).isNull();
        assertThat(linha.get("codigo_ativacao_hash")).isNotNull();

        ativar(codigo).andExpect(status().isCreated());
        ativar(codigo).andExpect(status().isUnauthorized());
        java.util.List<String> eventos = BANCO.admin.withHandle(h -> h.createQuery("select tipo from agente_evento "
                + "where agente_id = :a order by id").bind("a", emitido.agenteId()).mapTo(String.class).list());
        assertThat(eventos).containsExactly("CODIGO_EMITIDO", "ATIVADO");
    }

    private ResultActions ativar(String codigo) throws Exception {
        return mvc.perform(post("/v1/agente/ativacao").contentType("application/json")
                .content(json.writeValueAsString(Map.of(
                        "codigo", codigo, "nome", "servidor-erp", "so", "windows", "versao", "0.1.0"))));
    }
}
