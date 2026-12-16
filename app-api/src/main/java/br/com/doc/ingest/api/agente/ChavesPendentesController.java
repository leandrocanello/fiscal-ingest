package br.com.doc.ingest.api.agente;

import br.com.doc.ingest.domain.catalogo.PaginaChavesSaida;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.usecase.ListarChavesPendentesUseCase;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;

/**
 * {@code GET /v1/agente/empresas/{cnpj}/chaves-saida-pendentes} (ADR-032; DA-112): chaves de SAÍDA sem XML
 * confiável de uma empresa do agente, para a busca dirigida no ERP. Paginada por cursor ({@code apos}), nunca
 * por offset (§11.2). Os parâmetros são lidos como texto e validados aqui, para o erro não ecoar o valor.
 */
@RestController
public class ChavesPendentesController {

    static final String CAMINHO = "/v1/agente/empresas/{cnpj}/chaves-saida-pendentes";
    static final int LIMITE_PADRAO = 100;

    private final ListarChavesPendentesUseCase listar;

    public ChavesPendentesController(ListarChavesPendentesUseCase listar) {
        this.listar = listar;
    }

    @GetMapping(path = CAMINHO, produces = MediaType.APPLICATION_JSON_VALUE)
    public RespostaChavesPendentes listar(AgenteAutenticado agente,
                                          @PathVariable("cnpj") String cnpj,
                                          @RequestParam(name = "apos", required = false) String apos,
                                          @RequestParam(name = "limite", required = false) String limite) {
        Optional<Long> cursor = apos == null ? Optional.empty() : Optional.of(numero(apos, 1, Long.MAX_VALUE));
        int tamanho = limite == null ? LIMITE_PADRAO : (int) numero(limite, 1, PaginaChavesSaida.LIMITE_MAXIMO);
        if (!Cnpj.valido(cnpj)) {
            throw new EmpresaNaoEncontradaException();
        }
        return listar.listar(agente.origem(), new Cnpj(cnpj), cursor, tamanho)
                .map(RespostaChavesPendentes::de)
                .orElseThrow(EmpresaNaoEncontradaException::new);
    }

    private static long numero(String texto, long minimo, long maximo) {
        long valor;
        try {
            valor = Long.parseLong(texto);
        } catch (NumberFormatException e) {
            throw new ParametroInvalidoException();
        }
        if (valor < minimo || valor > maximo) {
            throw new ParametroInvalidoException();
        }
        return valor;
    }
}
