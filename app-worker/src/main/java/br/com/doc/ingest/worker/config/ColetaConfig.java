package br.com.doc.ingest.worker.config;

import br.com.doc.ingest.adapter.nfe.NfeNacionalAdapter;
import br.com.doc.ingest.adapter.nfe.cert.CacheSslContext;
import br.com.doc.ingest.adapter.nfe.cert.CarregadorPfx;
import br.com.doc.ingest.adapter.nfe.cert.FabricaSslContext;
import br.com.doc.ingest.adapter.nfe.cert.FornecedorTransporteMtls;
import br.com.doc.ingest.adapter.nfe.cert.TruststoreIcpBrasil;
import br.com.doc.ingest.adapter.nfe.soap.TipoAmbiente;
import br.com.doc.ingest.adapter.nfe.transporte.TransporteHttpJdk;
import br.com.doc.ingest.certvault.CofreLocal;
import br.com.doc.ingest.certvault.ConfiancaIcp;
import br.com.doc.ingest.certvault.EnvelopeCifrado;
import br.com.doc.ingest.certvault.ValidadorPfx;
import br.com.doc.ingest.domain.adapter.SourceAdapter;
import br.com.doc.ingest.domain.blob.BlobStore;
import br.com.doc.ingest.domain.coleta.PedidoReivindicacao;
import br.com.doc.ingest.domain.cofre.CofreDeCertificados;
import br.com.doc.ingest.domain.model.FonteId;
import br.com.doc.ingest.infra.blob.FabricaClienteS3;
import br.com.doc.ingest.infra.blob.S3BlobStore;
import br.com.doc.ingest.infra.blob.S3Config;
import br.com.doc.ingest.infra.postgres.FabricaJdbi;
import br.com.doc.ingest.infra.postgres.JdbiCertificadoDaColeta;
import br.com.doc.ingest.infra.postgres.JdbiEstadoColeta;
import br.com.doc.ingest.infra.postgres.JdbiFilaColeta;
import br.com.doc.ingest.infra.postgres.JdbiRegistroTentativas;
import br.com.doc.ingest.infra.postgres.JdbiRepositorioCertificados;
import br.com.doc.ingest.infra.postgres.PostgresConfig;
import br.com.doc.ingest.infra.postgres.RelayOutbox;
import br.com.doc.ingest.worker.coleta.CertificadoDaColeta;
import br.com.doc.ingest.worker.coleta.CodecDocsColetados;
import br.com.doc.ingest.worker.coleta.ColetaAutenticada;
import br.com.doc.ingest.worker.coleta.FabricaAdapterColeta;
import br.com.doc.ingest.worker.laco.LacoWorker;
import org.jdbi.v3.core.Jdbi;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.s3.S3Client;

import java.net.URI;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Composição da coleta pull (§6.3; ADR-027): Postgres com o login da aplicação (DA-93), S3, cofre local com
 * KEK do ambiente, mTLS com cache de {@code SSLContext}, uma fábrica que cria um {@link NfeNacionalAdapter} novo
 * por coleta (DA-91) e o {@link LacoWorker}. Endpoints, credenciais e KEK vêm só da configuração (inv. 13 e 14).
 */
@Configuration(proxyBeanMethods = false)
public class ColetaConfig {

    /** Fonte atendida pelo {@link NfeNacionalAdapter}. */
    static final FonteId FONTE_NFE_AN = new FonteId("NFE_AN");

    @Bean
    Clock relogio() {
        return Clock.systemUTC();
    }

    @Bean
    Jdbi jdbiWorker(@Value("${fiscal.postgres.url}") String url,
                    @Value("${fiscal.postgres.usuario}") String usuario,
                    @Value("${fiscal.postgres.senha}") char[] senha) {
        return FabricaJdbi.criar(new PostgresConfig(url, usuario, senha));
    }

    @Bean(destroyMethod = "close")
    S3Client clienteS3(@Value("${fiscal.s3.endpoint}") URI endpoint,
                       @Value("${fiscal.s3.regiao}") String regiao,
                       @Value("${fiscal.s3.bucket}") String bucket,
                       @Value("${fiscal.s3.access-key}") String accessKey,
                       @Value("${fiscal.s3.secret-key}") char[] secretKey) {
        return FabricaClienteS3.criar(new S3Config(endpoint, regiao, bucket, accessKey, secretKey, null, null));
    }

    @Bean
    BlobStore blobStore(S3Client s3, @Value("${fiscal.s3.bucket}") String bucket) {
        return new S3BlobStore(s3, bucket);
    }

    /** ACs raiz ICP-Brasil; {@code fiscal.nfe.truststore} (FISCAL_TRUSTSTORE) substitui o padrão do classpath. */
    @Bean
    KeyStore confiancaIcp(@Value("${fiscal.nfe.truststore:}") String truststore) {
        return TruststoreIcpBrasil.carregar(truststore.isBlank()
                ? Map.of() : Map.of(TruststoreIcpBrasil.VARIAVEL, truststore));
    }

    @Bean
    CofreDeCertificados cofre(KeyStore confiancaIcp, BlobStore blobs, Jdbi jdbi, Clock relogio,
                              @Value("${fiscal.cofre.kek-id:}") String kekId,
                              @Value("${fiscal.cofre.kek-base64:}") String kekBase64) {
        // o worker só abre certificados; o validador existe porque o CofreLocal também guarda
        var validador = new ValidadorPfx(new ConfiancaIcp(raizes(confiancaIcp), List.of()), relogio,
                ValidadorPfx.LIMITE_PADRAO_BYTES);
        return new CofreLocal(validador, new EnvelopeCifrado(), KekDoAmbiente.ler(kekId, kekBase64), blobs,
                new JdbiRepositorioCertificados(jdbi), relogio);
    }

    @Bean
    CacheSslContext cacheSslContext(KeyStore confiancaIcp, Clock relogio,
                                    @Value("${fiscal.nfe.mtls.cache-capacidade:1000}") int capacidade,
                                    @Value("${fiscal.nfe.mtls.cache-ttl:1h}") Duration ttl) {
        return new CacheSslContext(new CarregadorPfx(), new FabricaSslContext(), confiancaIcp, relogio,
                capacidade, ttl);
    }

    @Bean
    FornecedorTransporteMtls fornecedorTransporte(CacheSslContext cache,
                                                  @Value("${fiscal.nfe.transporte.timeout:30s}") Duration timeout) {
        return new FornecedorTransporteMtls(cache, timeout, TransporteHttpJdk.LIMITE_PADRAO_BYTES);
    }

    @Bean
    FabricaAdapterColeta fabricaAdapterColeta(PropriedadesNfe nfe, BlobStore blobs, Clock relogio,
                                              FornecedorTransporteMtls fornecedor) {
        return (fonte, ambiente) -> {
            if (!FONTE_NFE_AN.equals(fonte)) {
                return Optional.empty();
            }
            return nfe.distribuicaoUrl(ambiente).map(url -> (SourceAdapter) new NfeNacionalAdapter(
                    fonte, TipoAmbiente.valueOf(ambiente.name()), url, blobs, relogio, fornecedor));
        };
    }

    @Bean
    CertificadoDaColeta certificadoDaColeta(Jdbi jdbi) {
        var consulta = new JdbiCertificadoDaColeta(jdbi);
        return chave -> consulta.buscar(chave)
                .map(r -> new CertificadoDaColeta.Referencia(r.tenantId(), r.certificadoId()));
    }

    @Bean
    JdbiEstadoColeta estadoColeta(Jdbi jdbi, Clock relogio) {
        return new JdbiEstadoColeta(jdbi, relogio);
    }

    @Bean
    JdbiFilaColeta filaColeta(Jdbi jdbi, Clock relogio) {
        return new JdbiFilaColeta(jdbi, relogio);
    }

    @Bean
    CodecDocsColetados codecDocsColetados() {
        return new CodecDocsColetados();
    }

    @Bean
    JdbiRegistroTentativas registroTentativas(Jdbi jdbi) {
        return new JdbiRegistroTentativas(jdbi);
    }

    @Bean
    ColetaAutenticada coletaAutenticada(CertificadoDaColeta certificados, CofreDeCertificados cofre,
                                        FabricaAdapterColeta fabrica, JdbiEstadoColeta estado,
                                        JdbiFilaColeta fila, CodecDocsColetados codec,
                                        JdbiRegistroTentativas tentativas, Clock relogio,
                                        PropriedadesWorker worker) {
        return new ColetaAutenticada(certificados, cofre, fabrica, estado, fila, codec, tentativas, relogio,
                worker.politicaColeta());
    }

    @Bean
    LacoWorker lacoWorker(JdbiFilaColeta fila, ColetaAutenticada coleta, RelayOutbox relay,
                          PropriedadesWorker worker) {
        return new LacoWorker(fila, coleta::coletar, relay::publicarPendentes,
                new PedidoReivindicacao(worker.id(), worker.lease(), worker.tamanhoClaim()));
    }

    private static Set<X509Certificate> raizes(KeyStore confianca) {
        try {
            Set<X509Certificate> raizes = new HashSet<>();
            for (String alias : java.util.Collections.list(confianca.aliases())) {
                if (confianca.getCertificate(alias) instanceof X509Certificate c) {
                    raizes.add(c);
                }
            }
            return raizes;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("truststore ICP-Brasil ilegível");
        }
    }
}
