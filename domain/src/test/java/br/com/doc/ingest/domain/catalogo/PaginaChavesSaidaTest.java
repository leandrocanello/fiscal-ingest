package br.com.doc.ingest.domain.catalogo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PaginaChavesSaidaTest {

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 499, 500})
    void limiteEntre1e500(int limite) {
        assertThatCode(() -> PaginaChavesSaida.validarLimite(limite)).doesNotThrowAnyException();
        assertThat(PaginaChavesSaida.LIMITE_MAXIMO).isEqualTo(500);
    }

    @ParameterizedTest
    @ValueSource(ints = {Integer.MIN_VALUE, -1, 0, 501, Integer.MAX_VALUE})
    void limiteForaDaFaixaEhRecusado(int limite) {
        assertThatThrownBy(() -> PaginaChavesSaida.validarLimite(limite))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void itensSaoCopiadosENulosRecusados() {
        List<ChaveSaidaSemXml> mutavel = new ArrayList<>();
        PaginaChavesSaida pagina = new PaginaChavesSaida(mutavel, Optional.empty());
        assertThat(pagina.itens()).isEmpty();
        assertThatThrownBy(() -> pagina.itens().add(null)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> new PaginaChavesSaida(null, Optional.empty())).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new PaginaChavesSaida(List.of(), null)).isInstanceOf(NullPointerException.class);
    }
}
