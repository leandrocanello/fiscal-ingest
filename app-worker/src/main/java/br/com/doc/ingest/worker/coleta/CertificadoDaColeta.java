package br.com.doc.ingest.worker.coleta;

import br.com.doc.ingest.domain.coleta.ChaveColeta;

import java.util.Optional;

/**
 * Qual certificado abre a coleta de um {@code (fonte, cnpj_consultado, ambiente)} (DA-90). Devolve só
 * ids; quem decifra o .pfx é o cofre, que confere o tenant de novo.
 */
public interface CertificadoDaColeta {

    /** Ids para {@code CofreDeCertificados.abrir(tenantId, certificadoId)}. */
    record Referencia(long tenantId, long certificadoId) { }

    /** Vazio se o estado não existe ou não tem certificado vinculado. */
    Optional<Referencia> buscar(ChaveColeta chave);
}
