package br.com.doc.ingest.domain.push;

import br.com.doc.ingest.domain.model.Cnpj;

import java.util.List;

/** O que a porta devolve de uma ativação aceita: o tenant, o agente e os CNPJs que ele pode enviar. */
public record AtivacaoRegistrada(long tenantId, long agenteId, List<Cnpj> empresas) {

    public AtivacaoRegistrada {
        if (tenantId <= 0 || agenteId <= 0) {
            throw new IllegalArgumentException("tenantId e agenteId devem ser positivos");
        }
        empresas = List.copyOf(empresas);
    }
}
