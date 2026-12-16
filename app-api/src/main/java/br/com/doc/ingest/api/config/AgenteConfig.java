package br.com.doc.ingest.api.config;

import br.com.doc.ingest.domain.push.AtivacoesAgente;
import br.com.doc.ingest.domain.usecase.AtivarAgenteUseCase;
import br.com.doc.ingest.infra.postgres.JdbiAtivacoesAgente;
import org.jdbi.v3.core.Jdbi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.security.SecureRandom;
import java.time.Clock;

/**
 * Composição da API do agente (E5-S09; DA-112). Por ora só a ativação; a consulta de chaves pendentes e a
 * validade configurável entram nos passos seguintes do plano.
 */
@Configuration(proxyBeanMethods = false)
public class AgenteConfig {

    @Bean
    SecureRandom aleatorioAgente() {
        return new SecureRandom();
    }

    @Bean
    AtivacoesAgente ativacoesAgente(Jdbi jdbi, Clock relogio) {
        return new JdbiAtivacoesAgente(jdbi, relogio);
    }

    @Bean
    AtivarAgenteUseCase ativarAgenteUseCase(AtivacoesAgente ativacoes, SecureRandom aleatorioAgente,
                                            Clock relogio) {
        return new AtivarAgenteUseCase(ativacoes, aleatorioAgente, relogio);
    }
}
