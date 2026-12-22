package br.com.doc.ingest.adapter.nfse;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.doc.ingest.domain.model.Ambiente;
import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.Nsu;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("ChavesBlobAdn (layout §8.1 do pull do ADN, DA-126)")
class ChavesBlobAdnTest {

    private static final String SHA = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final Cnpj CNPJ = new Cnpj("11111111000191");

    @Test
    @DisplayName("envelope: raw/pull/NFSE_ADN/{amb}/{cnpj}/aaaa/mm/dd (UTC)/sha.envelope.json")
    void chaveDoEnvelope() {
        // 23:30 em -03:00 já é dia 28 em UTC
        var chave = ChavesBlobAdn.envelope(FonteAdn.NFSE_ADN, Ambiente.PRODUCAO, CNPJ,
                Instant.parse("2026-10-28T02:30:00Z"), SHA);

        assertThat(chave).isEqualTo("raw/pull/NFSE_ADN/PRODUCAO/11111111000191/2026/10/28/" + SHA + ".envelope.json");
    }

    @Test
    @DisplayName("documento: raw/pull/NFSE_ADN/{amb}/{cnpj}/nsu/<nsu 15 dígitos>-sha.xml")
    void chaveDoDocumento() {
        var chave = ChavesBlobAdn.documento(FonteAdn.NFSE_ADN, Ambiente.HOMOLOGACAO, CNPJ, new Nsu(42), SHA);

        assertThat(chave).isEqualTo("raw/pull/NFSE_ADN/HOMOLOGACAO/11111111000191/nsu/000000000000042-" + SHA + ".xml");
    }

    @Test
    @DisplayName("ambiente entra na chave: homologação não colide com produção")
    void ambienteSeparaAsChaves() {
        assertThat(ChavesBlobAdn.documento(FonteAdn.NFSE_ADN, Ambiente.PRODUCAO, CNPJ, new Nsu(1), SHA))
                .isNotEqualTo(ChavesBlobAdn.documento(FonteAdn.NFSE_ADN, Ambiente.HOMOLOGACAO, CNPJ, new Nsu(1), SHA));
    }

    @Test
    @DisplayName("CNPJ alfanumérico vai intacto na chave")
    void cnpjAlfanumerico() {
        var chave = ChavesBlobAdn.documento(FonteAdn.NFSE_ADN, Ambiente.PRODUCAO, new Cnpj("12ABC34501DE35"),
                new Nsu(7), SHA);

        assertThat(chave).startsWith("raw/pull/NFSE_ADN/PRODUCAO/12ABC34501DE35/nsu/");
    }
}
