package br.com.doc.ingest.worker.config;

import br.com.doc.ingest.worker.laco.LacoWorker;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Agenda o laço do worker. Ligado por padrão; {@code fiscal.worker.agendamento.ligado=false} desliga
 * (testes de subida e execução manual de {@code ciclo()}).
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "fiscal.worker.agendamento", name = "ligado", havingValue = "true",
        matchIfMissing = true)
public class AgendamentoConfig {

    @Bean
    AgendamentoWorker agendamentoWorker(LacoWorker laco) {
        return new AgendamentoWorker(laco);
    }
}
