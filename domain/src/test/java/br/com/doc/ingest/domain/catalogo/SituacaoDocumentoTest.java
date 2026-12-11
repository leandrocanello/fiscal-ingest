package br.com.doc.ingest.domain.catalogo;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SituacaoDocumentoTest {

    /**
     * A fusão do documento (DA-27) depende desta ordem: a situação nunca regride. {@code SO_CHAVE}
     * (nota de saída conhecida só pela chave, ADR-032) é a menor (DA-103).
     */
    @Test
    void ordemDeclaradaVaiDaChaveADenegada() {
        assertThat(SituacaoDocumento.values()).containsExactly(
                SituacaoDocumento.SO_CHAVE,
                SituacaoDocumento.SO_RESUMO,
                SituacaoDocumento.AUTORIZADA,
                SituacaoDocumento.CANCELADA,
                SituacaoDocumento.DENEGADA);
    }
}
