package br.com.doc.ingest.domain.feed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class MudancaCatalogoTest {

    private static final Instant AGORA = Instant.parse("2026-12-11T10:00:00Z");

    @Test
    void rejeitaIdsNaoPositivosENulos() {
        assertThatThrownBy(() -> new MudancaCatalogo(0, 2, 3, 4, TipoMudanca.RECEBIDO, AGORA))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MudancaCatalogo(1, -2, 3, 4, TipoMudanca.RECEBIDO, AGORA))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MudancaCatalogo(1, 2, 0, 4, TipoMudanca.RECEBIDO, AGORA))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MudancaCatalogo(1, 2, 3, 0, TipoMudanca.RECEBIDO, AGORA))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MudancaCatalogo(1, 2, 3, 4, null, AGORA))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new MudancaCatalogo(1, 2, 3, 4, TipoMudanca.RECEBIDO, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void idempotenciaEhEstavel() {
        var a = new MudancaCatalogo(1, 2, 3, 4, TipoMudanca.ATUALIZADO, AGORA);
        var b = new MudancaCatalogo(1, 2, 3, 4, TipoMudanca.ATUALIZADO, AGORA.plusSeconds(60));

        assertThat(a.chaveIdempotencia()).isEqualTo("catalogo:4:2:ATUALIZADO");
        assertThat(b.chaveIdempotencia()).isEqualTo(a.chaveIdempotencia());
        assertThat(new MudancaCatalogo(1, 2, 3, 4, TipoMudanca.RECEBIDO, AGORA).chaveIdempotencia())
                .isNotEqualTo(a.chaveIdempotencia());
    }
}
