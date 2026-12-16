package br.com.doc.ingest.adapter.nfse.transporte;

import br.com.doc.ingest.domain.adapter.Credencial;

/**
 * Cria o {@link TransporteRest} de uma credencial (mTLS em produção, montado na composição; HTTP simples
 * nos testes com WireMock). Quem implementa não deve reter a {@link Credencial}.
 */
@FunctionalInterface
public interface FornecedorTransporteRest {

    TransporteRest para(Credencial credencial);
}
