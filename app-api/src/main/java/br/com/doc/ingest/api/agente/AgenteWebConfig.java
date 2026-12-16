package br.com.doc.ingest.api.agente;

import br.com.doc.ingest.domain.push.AutenticadorIngestao;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

/** Registra o {@link AgenteAutenticadoResolver} no Spring MVC (DA-112). */
@Configuration(proxyBeanMethods = false)
public class AgenteWebConfig implements WebMvcConfigurer {

    private final AutenticadorIngestao autenticador;

    public AgenteWebConfig(AutenticadorIngestao autenticador) {
        this.autenticador = autenticador;
    }

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new AgenteAutenticadoResolver(autenticador));
    }
}
