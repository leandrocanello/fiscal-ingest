package br.com.doc.ingest.api.config;

import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.push.AutenticadorIngestao;
import br.com.doc.ingest.domain.push.Recebimentos;
import br.com.doc.ingest.domain.usecase.ReceberArquivoUseCase;
import br.com.doc.ingest.infra.postgres.FabricaJdbi;
import br.com.doc.ingest.infra.postgres.JdbiAutenticadorIngestao;
import br.com.doc.ingest.infra.postgres.JdbiRecebimentos;
import br.com.doc.ingest.infra.postgres.PostgresConfig;
import br.com.doc.ingest.infra.postgres.TransacaoPorTenant;
import org.jdbi.v3.core.Jdbi;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * Composição da porta push no app-api (§19; ADR-027): o domínio e o {@code infra-postgres} não conhecem
 * Spring, então os beans nascem aqui. Conexão com o login da aplicação ({@code fiscal_app}, sem superuser:
 * a RLS vale); as migrations não rodam aqui.
 *
 * <p>O {@link BlobStore} não é criado aqui: a composição com o S3 real fica para a E3-S08/Fase 10, e os
 * testes injetam um em memória. Sem um bean de {@code BlobStore}, a aplicação não sobe.
 */
@Configuration(proxyBeanMethods = false)
public class IngestaoConfig {

    @Bean
    Jdbi jdbiIngestao(@Value("${fiscal.postgres.url}") String url,
                      @Value("${fiscal.postgres.usuario}") String usuario,
                      @Value("${fiscal.postgres.senha}") char[] senha) {
        return FabricaJdbi.criar(new PostgresConfig(url, usuario, senha));
    }

    @Bean
    TransacaoPorTenant transacaoPorTenant(Jdbi jdbi) {
        return new TransacaoPorTenant(jdbi);
    }

    @Bean
    Recebimentos recebimentos(TransacaoPorTenant transacao) {
        return new JdbiRecebimentos(transacao);
    }

    @Bean
    AutenticadorIngestao autenticadorIngestao(Jdbi jdbi) {
        return new JdbiAutenticadorIngestao(jdbi);
    }

    @Bean
    Clock relogio() {
        return Clock.systemUTC();
    }

    @Bean
    ReceberArquivoUseCase receberArquivoUseCase(BlobStore blobs, Recebimentos recebimentos, Clock relogio) {
        return new ReceberArquivoUseCase(blobs, recebimentos, relogio);
    }
}
