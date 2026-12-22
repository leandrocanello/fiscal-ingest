package br.com.doc.ingest.adapter.nfse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.com.doc.ingest.domain.model.Cnpj;
import br.com.doc.ingest.domain.model.FixturesFiscais;
import br.com.doc.ingest.domain.model.Nsu;
import java.net.URI;
import org.junit.jupiter.api.Test;

class UrlConsultaAdnTest {

    private static final Cnpj CNPJ = new Cnpj(FixturesFiscais.cnpj("112223330001"));
    private static final Cnpj CNPJ_ALFA = new Cnpj("12ABC34501DE35");

    @Test
    void montaGetPorNsuComCnpjConsultaELote() {
        URI url = UrlConsultaAdn.de(URI.create("https://adn.teste.local/contribuintes/DFe"),
                new Nsu(42), CNPJ);

        assertThat(url.toString()).isEqualTo(
                "https://adn.teste.local/contribuintes/DFe/42?cnpjConsulta=" + CNPJ.valor() + "&lote=true");
    }

    @Test
    void barraFinalNaBaseNaoDuplica() {
        URI semBarra = UrlConsultaAdn.de(URI.create("http://localhost:8080/DFe"), new Nsu(7), CNPJ);
        URI comBarra = UrlConsultaAdn.de(URI.create("http://localhost:8080/DFe/"), new Nsu(7), CNPJ);

        assertThat(comBarra).isEqualTo(semBarra);
        assertThat(semBarra.getPath()).isEqualTo("/DFe/7");
    }

    @Test
    void nsuZeroViraBarraZero() {
        URI url = UrlConsultaAdn.de(URI.create("http://localhost:8080/DFe"), new Nsu(0), CNPJ);

        assertThat(url.getPath()).isEqualTo("/DFe/0");
    }

    @Test
    void cnpjAlfanumericoVaiIntactoEmMaiusculas() {
        URI url = UrlConsultaAdn.de(URI.create("http://localhost:8080/DFe"), new Nsu(1), CNPJ_ALFA);

        assertThat(url.getQuery()).isEqualTo("cnpjConsulta=12ABC34501DE35&lote=true");
    }

    @Test
    void sempreLevaCnpjConsultaENuncaCpfConsulta() {
        URI url = UrlConsultaAdn.de(URI.create("http://localhost:8080/DFe"), new Nsu(3), CNPJ);

        assertThat(url.getQuery()).contains("cnpjConsulta=").doesNotContain("cpfConsulta");
    }

    @Test
    void recusaArgumentoNulo() {
        URI base = URI.create("http://localhost:8080/DFe");
        assertThatThrownBy(() -> UrlConsultaAdn.de(null, new Nsu(1), CNPJ))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> UrlConsultaAdn.de(base, null, CNPJ))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> UrlConsultaAdn.de(base, new Nsu(1), null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void recusaBaseComQueryOuFragmento() {
        assertThatThrownBy(() -> UrlConsultaAdn.de(URI.create("http://localhost/DFe?x=1"), new Nsu(1), CNPJ))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> UrlConsultaAdn.de(URI.create("http://localhost/DFe#a"), new Nsu(1), CNPJ))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
