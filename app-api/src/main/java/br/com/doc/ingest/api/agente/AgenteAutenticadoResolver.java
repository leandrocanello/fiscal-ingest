package br.com.doc.ingest.api.agente;

import br.com.doc.ingest.domain.push.AutenticadorIngestao;
import br.com.doc.ingest.domain.push.CanalRecebimento;
import br.com.doc.ingest.domain.push.OrigemAutenticada;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import java.util.Arrays;
import java.util.Optional;

/**
 * Resolve {@link AgenteAutenticado} pelo cabeçalho {@code Authorization: Bearer} (DA-112, molde da DA-110):
 * a autenticação é exigida pelo tipo do parâmetro do handler, não por prefixo de URI (achado 3 da E5-S02).
 * Sem credencial de agente ativa → {@link AgenteNaoAutenticadoException} (401). Falha ao consultar propaga
 * {@code FalhaAutenticacaoException} (503). O token fica num {@code char[]} zerado depois do uso (inv. 13).
 */
public class AgenteAutenticadoResolver implements HandlerMethodArgumentResolver {

    private static final String PREFIXO_BEARER = "Bearer ";

    private final AutenticadorIngestao autenticador;

    public AgenteAutenticadoResolver(AutenticadorIngestao autenticador) {
        this.autenticador = autenticador;
    }

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.getParameterType() == AgenteAutenticado.class;
    }

    @Override
    public AgenteAutenticado resolveArgument(MethodParameter parameter, ModelAndViewContainer mav,
                                             NativeWebRequest request, WebDataBinderFactory binder) {
        return autenticar(request.getHeader(HttpHeaders.AUTHORIZATION))
                .filter(o -> o.canal() == CanalRecebimento.AGENTE)
                .map(AgenteAutenticado::new)
                .orElseThrow(AgenteNaoAutenticadoException::new);
    }

    private Optional<OrigemAutenticada> autenticar(String cabecalho) {
        if (cabecalho == null || !cabecalho.regionMatches(true, 0, PREFIXO_BEARER, 0, PREFIXO_BEARER.length())) {
            return Optional.empty();
        }
        char[] token = new char[cabecalho.length() - PREFIXO_BEARER.length()];
        cabecalho.getChars(PREFIXO_BEARER.length(), cabecalho.length(), token, 0);
        try {
            return token.length == 0 ? Optional.empty() : autenticador.autenticar(token);
        } finally {
            Arrays.fill(token, '\0');
        }
    }
}
