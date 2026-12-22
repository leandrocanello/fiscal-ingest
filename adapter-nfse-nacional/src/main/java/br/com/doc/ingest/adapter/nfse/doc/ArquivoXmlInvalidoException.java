package br.com.doc.ingest.adapter.nfse.doc;

/** {@code ArquivoXml} do ADN que não pôde ser decodificado. A mensagem nunca traz o conteúdo (inv. 13). */
public final class ArquivoXmlInvalidoException extends RuntimeException {

    public ArquivoXmlInvalidoException(String mensagem) {
        super(mensagem);
    }
}
