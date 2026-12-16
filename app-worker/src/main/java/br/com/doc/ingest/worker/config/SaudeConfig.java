package br.com.doc.ingest.worker.config;

import org.jdbi.v3.core.Jdbi;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;

/**
 * Indicadores de saúde do worker (§20, DA-92): Postgres ({@code select 1} com o login da aplicação) e o bucket
 * do S3 ({@code headBucket}). O detalhe de falha nunca sai pela resposta HTTP ({@code show-details=never}) e,
 * por garantia, os indicadores só anexam o nome da exceção, nunca a mensagem (inv. 13). O sufixo
 * {@code HealthIndicator} some do nome: os componentes são {@code postgres} e {@code blobStore}.
 */
@Configuration(proxyBeanMethods = false)
public class SaudeConfig {

    @Bean
    HealthIndicator postgresHealthIndicator(Jdbi jdbi) {
        return () -> {
            try {
                jdbi.withHandle(h -> h.createQuery("select 1").mapTo(Integer.class).one());
                return Health.up().build();
            } catch (RuntimeException e) {
                return Health.down().withDetail("erro", e.getClass().getSimpleName()).build();
            }
        };
    }

    @Bean
    HealthIndicator blobStoreHealthIndicator(S3Client s3, @Value("${fiscal.s3.bucket}") String bucket) {
        return () -> {
            try {
                s3.headBucket(HeadBucketRequest.builder().bucket(bucket).build());
                return Health.up().build();
            } catch (RuntimeException e) {
                return Health.down().withDetail("erro", e.getClass().getSimpleName()).build();
            }
        };
    }
}
