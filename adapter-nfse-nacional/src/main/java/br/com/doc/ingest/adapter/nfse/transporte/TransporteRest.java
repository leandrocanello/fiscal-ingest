package br.com.doc.ingest.adapter.nfse.transporte;

import java.net.URI;

/** Porta interna do adapter do ADN: faz um GET e devolve a resposta sem interpretá-la. */
public interface TransporteRest {

    ResultadoHttp buscar(URI url);
}
