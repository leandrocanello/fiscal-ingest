package br.com.doc.ingest.domain.push;

import br.com.doc.ingest.domain.model.Cnpj;

import java.util.Optional;

/**
 * Porta de leitura: as empresas que um agente pode enviar e consultar ({@code agente_empresa}; §10.4, inv. 9).
 */
public interface EmpresasDoAgente {

    /**
     * Id da empresa de {@code cnpj}, se ela estiver vinculada ao agente no tenant e ativa.
     *
     * @return vazio se não há vínculo, a empresa não existe, está inativa ou é de outro tenant
     * @throws FalhaAtivacaoException se a leitura falhar (sem causa — inv. 13)
     */
    Optional<Long> empresaDoAgente(long tenantId, long agenteId, Cnpj cnpj);
}
