package br.com.doc.ingest.domain.consentimento;

import br.com.doc.ingest.domain.coleta.ChaveColeta;

/**
 * Porta: a coleta de um CNPJ consultado está consentida? A coleta não tem tenant (§8.1), o consentimento tem:
 * basta um tenant ativo, com empresa ativa daquele {@code (cnpj, ambiente)}, com {@code COLETA_DFE} vigente
 * (D1 (a) e D2 (a) da E4-S03; vale também para a empresa do tipo escritório). A hora é a do relógio da implementação.
 */
public interface ConsentimentoColeta {

    boolean consentida(ChaveColeta chave);
}
