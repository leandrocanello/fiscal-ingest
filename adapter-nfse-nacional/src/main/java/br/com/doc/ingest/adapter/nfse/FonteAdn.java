package br.com.doc.ingest.adapter.nfse;

import br.com.doc.ingest.domain.model.FonteId;

/** Identidade da fonte NFS-e nacional (ADN) no core (ADR-032; E6-S02). */
public final class FonteAdn {

    /** Fonte da distribuição de DF-e do Ambiente de Dados Nacional da NFS-e. */
    public static final FonteId NFSE_ADN = new FonteId("NFSE_ADN");

    private FonteAdn() {
    }
}
