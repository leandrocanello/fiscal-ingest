package br.com.doc.ingest.domain.usecase;

import br.com.doc.ingest.domain.catalogo.ConsultaChavesSaidaSemXml;
import br.com.doc.ingest.domain.catalogo.PaginaChavesSaida;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.push.CanalRecebimento;
import br.com.doc.ingest.domain.push.EmpresasDoAgente;
import br.com.doc.ingest.domain.push.OrigemAutenticada;

import java.util.Objects;
import java.util.Optional;

/**
 * Chaves de SAÍDA sem XML confiável de uma empresa do agente, para a busca dirigida no ERP (ADR-032, E5-S09).
 * O agente só vê as empresas vinculadas a ele (inv. 9): CNPJ fora do vínculo dá vazio, igual ao inexistente.
 */
public final class ListarChavesPendentesUseCase {

    private final EmpresasDoAgente empresas;
    private final ConsultaChavesSaidaSemXml consulta;

    public ListarChavesPendentesUseCase(EmpresasDoAgente empresas, ConsultaChavesSaidaSemXml consulta) {
        this.empresas = Objects.requireNonNull(empresas, "empresas");
        this.consulta = Objects.requireNonNull(consulta, "consulta");
    }

    /**
     * @param origem agente autenticado (canal {@code AGENTE})
     * @param apos   cursor exclusivo ({@code documentoId}) da página anterior
     * @param limite de 1 a {@value PaginaChavesSaida#LIMITE_MAXIMO}
     * @return vazio se o CNPJ não é de empresa ativa vinculada ao agente
     * @throws IllegalArgumentException se a origem não for de agente ou o limite estiver fora da faixa
     */
    public Optional<PaginaChavesSaida> listar(OrigemAutenticada origem, Cnpj cnpj, Optional<Long> apos, int limite) {
        Objects.requireNonNull(origem, "origem");
        Objects.requireNonNull(cnpj, "cnpj");
        Objects.requireNonNull(apos, "apos");
        if (origem.canal() != CanalRecebimento.AGENTE) {
            throw new IllegalArgumentException("só o agente consulta chaves pendentes");
        }
        PaginaChavesSaida.validarLimite(limite);
        return empresas.empresaDoAgente(origem.tenantId(), origem.agenteId(), cnpj)
                .map(empresa -> consulta.listar(origem.tenantId(), empresa, apos, limite));
    }
}
