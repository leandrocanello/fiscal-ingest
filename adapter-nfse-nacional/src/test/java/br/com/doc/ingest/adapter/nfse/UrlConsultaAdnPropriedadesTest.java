package br.com.doc.ingest.adapter.nfse;

import static org.assertj.core.api.Assertions.assertThat;

import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FixturesFiscais;
import br.com.doc.ingest.domain.model.Nsu;
import java.net.URI;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.LongRange;

/** Inv. 1 (DA-124): o NSU que vai na URL é exatamente o do cursor, nunca outro. */
class UrlConsultaAdnPropriedadesTest {

    private static final Cnpj CNPJ = new Cnpj(FixturesFiscais.cnpj("112223330001"));

    @Property
    void nsuDaUrlEhOCursor(@ForAll @LongRange(min = 0, max = Long.MAX_VALUE) long valor) {
        URI url = UrlConsultaAdn.de(URI.create("http://localhost:8080/DFe/"), new Nsu(valor), CNPJ);

        String path = url.getPath();
        String ultimo = path.substring(path.lastIndexOf('/') + 1);
        assertThat(Long.parseLong(ultimo)).isEqualTo(valor);
        assertThat(url.getQuery()).isEqualTo("cnpjConsulta=" + CNPJ.valor() + "&lote=true");
    }
}
