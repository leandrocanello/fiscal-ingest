package br.com.doc.ingest.worker.config;

import br.com.doc.ingest.adapter.nfe.doczip.ParserDfeNfe;
import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.infra.postgres.JdbiCadastroEmpresas;
import br.com.doc.ingest.infra.postgres.JdbiCatalogo;
import br.com.doc.ingest.infra.postgres.JdbiNsuLedger;
import br.com.doc.ingest.infra.postgres.JdbiQuarentena;
import br.com.doc.ingest.infra.postgres.JdbiResultadosRecebimento;
import br.com.doc.ingest.infra.postgres.RelayOutbox;
import br.com.doc.ingest.infra.postgres.SequenciadorFeed;
import br.com.doc.ingest.infra.postgres.TransacaoPorTenant;
import br.com.doc.ingest.push.LimitesPush;
import br.com.doc.ingest.worker.coleta.CodecDocsColetados;
import br.com.doc.ingest.worker.coleta.ConsumidorDocsColetados;
import br.com.doc.ingest.worker.outbox.RoteadorOutbox;
import br.com.doc.ingest.worker.processador.ProcessadorColetado;
import br.com.doc.ingest.worker.push.ProcessadorRecebimento;
import org.jdbi.v3.core.Jdbi;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * Composição do estágio de processamento (§6.1, ADR-011): o relay da outbox entrega {@code docs.coletados} ao
 * processor do catálogo, {@code push.recebidos} ao processor da porta push e {@code catalogo.mudancas} ao
 * sequenciador do feed, pelo {@link RoteadorOutbox} (DA-94).
 */
@Configuration(proxyBeanMethods = false)
public class ProcessamentoConfig {

    @Bean
    ProcessadorColetado processadorColetado(BlobStore blobs, Jdbi jdbi, Clock relogio) {
        return new ProcessadorColetado(blobs, new ParserDfeNfe(), new JdbiCatalogo(jdbi, relogio),
                new JdbiCadastroEmpresas(jdbi), new JdbiQuarentena(jdbi, relogio));
    }

    @Bean
    ConsumidorDocsColetados consumidorDocsColetados(CodecDocsColetados codec, ProcessadorColetado processador,
                                                    Jdbi jdbi, Clock relogio) {
        // o localizador usa o ambiente da chave da mensagem; o do construtor só vale para registrar
        var localizador = new JdbiNsuLedger(jdbi, Ambiente.PRODUCAO, relogio);
        return new ConsumidorDocsColetados(codec, localizador, processador);
    }

    @Bean
    ProcessadorRecebimento processadorRecebimento(BlobStore blobs, Jdbi jdbi, Clock relogio) {
        return new ProcessadorRecebimento(blobs, new JdbiResultadosRecebimento(new TransacaoPorTenant(jdbi)),
                LimitesPush.PADRAO, relogio);
    }

    @Bean
    SequenciadorFeed sequenciadorFeed(Jdbi jdbi) {
        return new SequenciadorFeed(jdbi);
    }

    @Bean
    RoteadorOutbox roteadorOutbox(ConsumidorDocsColetados consumidor, ProcessadorRecebimento processador,
                                  SequenciadorFeed sequenciador) {
        return RoteadorOutbox.de(consumidor, processador, sequenciador);
    }

    @Bean
    RelayOutbox relayOutbox(Jdbi jdbi, Clock relogio, RoteadorOutbox roteador,
                            @Value("${fiscal.worker.outbox.tamanho-lote:100}") int tamanhoLote) {
        return new RelayOutbox(jdbi, relogio, roteador, tamanhoLote);
    }
}
