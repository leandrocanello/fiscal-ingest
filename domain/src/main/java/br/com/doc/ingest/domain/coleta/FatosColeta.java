package br.com.doc.ingest.domain.coleta;

import java.util.Objects;

/** Fatos que determinam o estado de uma chave de coleta (DA-52). */
public record FatosColeta(boolean consentida, SituacaoCertificado certificado, boolean pausado) {
    public FatosColeta {
        Objects.requireNonNull(certificado, "certificado");
    }
}
