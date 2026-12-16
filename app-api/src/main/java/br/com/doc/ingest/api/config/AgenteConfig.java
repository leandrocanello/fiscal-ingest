package br.com.doc.ingest.api.config;

import br.com.doc.ingest.domain.catalogo.ConsultaChavesSaidaSemXml;
import br.com.doc.ingest.domain.push.AtivacoesAgente;
import br.com.doc.ingest.domain.push.EmpresasDoAgente;
import br.com.doc.ingest.api.agente.PropriedadesAgente;
import br.com.doc.ingest.domain.usecase.AtivarAgenteUseCase;
import br.com.doc.ingest.domain.usecase.EmitirCodigoAtivacaoUseCase;
import br.com.doc.ingest.domain.usecase.ListarChavesPendentesUseCase;
import br.com.doc.ingest.domain.usecase.RevogarAgenteUseCase;
import br.com.doc.ingest.infra.postgres.JdbiAtivacoesAgente;
import br.com.doc.ingest.infra.postgres.JdbiChavesSaidaSemXml;
import br.com.doc.ingest.infra.postgres.JdbiEmpresasDoAgente;
import org.jdbi.v3.core.Jdbi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.security.SecureRandom;
import java.time.Clock;

/**
 * Composição da API do agente (E5-S09; DA-112): ativação, consulta de chaves pendentes, e os casos de
 * uso de emissão e revogação (DA-114: sem rota por ora; o tenant os usará pelo portal ou pela CLI do operador).
 * A validade do código vem de {@code agente.validade-codigo} ({@link PropriedadesAgente}).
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

    @Bean
    EmpresasDoAgente empresasDoAgente(Jdbi jdbi) {
        return new JdbiEmpresasDoAgente(jdbi);
    }

    @Bean
    ConsultaChavesSaidaSemXml consultaChavesSaidaSemXml(Jdbi jdbi) {
        return new JdbiChavesSaidaSemXml(jdbi);
    }

    @Bean
    ListarChavesPendentesUseCase listarChavesPendentesUseCase(EmpresasDoAgente empresas,
                                                              ConsultaChavesSaidaSemXml consulta) {
        return new ListarChavesPendentesUseCase(empresas, consulta);
    }

    @Bean
    EmitirCodigoAtivacaoUseCase emitirCodigoAtivacaoUseCase(AtivacoesAgente ativacoes, SecureRandom aleatorioAgente,
                                                            Clock relogio, PropriedadesAgente propriedades) {
        return new EmitirCodigoAtivacaoUseCase(ativacoes, aleatorioAgente, relogio, propriedades.validadeCodigo());
    }

    @Bean
    RevogarAgenteUseCase revogarAgenteUseCase(AtivacoesAgente ativacoes, Clock relogio) {
        return new RevogarAgenteUseCase(ativacoes, relogio);
    }
}
