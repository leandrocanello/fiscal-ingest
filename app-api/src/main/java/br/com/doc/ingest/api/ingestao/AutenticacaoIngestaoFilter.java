package br.com.doc.ingest.api.ingestao;

import br.com.doc.ingest.domain.push.AutenticadorIngestao;
import br.com.doc.ingest.domain.push.OrigemAutenticada;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;

/**
 * Autentica as requisições de {@code /v1/ingestao/**} pelo token {@code Bearer} do agente (DA-70), sem
 * Spring Security. A origem autenticada vai para o atributo {@link #ATRIBUTO_ORIGEM}; o token é copiado para
 * um {@code char[]} zerado depois do uso e nunca é registrado (inv. 13).
 * Sem credencial válida, responde 401 problem+json (RFC 9457) com {@code WWW-Authenticate: Bearer} e um
 * corpo fixo, que não ecoa nada da requisição.
 */
@Component
public class AutenticacaoIngestaoFilter extends OncePerRequestFilter {

    public static final String ATRIBUTO_ORIGEM = "br.com.doc.ingest.api.ingestao.origem";
    private static final String PREFIXO_BEARER = "Bearer ";
    static final String CORPO_401 = "{\"type\":\"about:blank\",\"title\":\"Unauthorized\",\"status\":401,"
            + "\"detail\":\"Credencial ausente ou inválida.\"}";

    private final AutenticadorIngestao autenticador;

    public AutenticacaoIngestaoFilter(AutenticadorIngestao autenticador) {
        this.autenticador = autenticador;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/v1/ingestao/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Optional<OrigemAutenticada> origem = autenticar(request.getHeader(HttpHeaders.AUTHORIZATION));
        if (origem.isEmpty()) {
            naoAutorizado(response);
            return;
        }
        request.setAttribute(ATRIBUTO_ORIGEM, origem.get());
        chain.doFilter(request, response);
    }

    private static void naoAutorizado(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(CORPO_401);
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
