package br.com.doc.ingest.domain.push;

import br.com.doc.ingest.domain.model.Cnpj;

import java.util.List;
import java.util.Objects;

/**
 * Resultado da ativação: o token da {@link CredencialAgente} é mostrado uma vez ao agente e não aparece no
 * {@code toString} (inv. 13).
 */
public record AgenteAtivado(long tenantId, long agenteId, List<Cnpj> empresas, CredencialAgente credencial) {

    public AgenteAtivado {
        empresas = List.copyOf(empresas);
        Objects.requireNonNull(credencial, "credencial");
    }

    @Override
    public String toString() {
        return "AgenteAtivado[tenantId=" + tenantId + ", agenteId=" + agenteId + ", empresas=" + empresas
                + ", credencial=***]";
    }
}
