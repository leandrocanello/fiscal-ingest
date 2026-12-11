package br.com.doc.ingest.infra.postgres;

import br.com.doc.ingest.domain.feed.MudancaCatalogo;
import br.com.doc.ingest.domain.feed.TipoMudanca;
import br.com.doc.ingest.domain.outbox.MensagemOutbox;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class CodecMudancaCatalogoTest {

    private static final Instant AGORA = Instant.parse("2026-12-11T10:15:30Z");

    @Test
    void geraJsonPlanoSoComNumerosEnumEInstante() {
        var m = new MudancaCatalogo(7, 42, 1001, 555, TipoMudanca.RECEBIDO, AGORA);

        MensagemOutbox msg = CodecMudancaCatalogo.codificar(m);

        assertThat(msg.payloadJson()).isEqualTo(
                "{\"tenant_id\":7,\"empresa_id\":42,\"documento_id\":1001,\"arquivo_id\":555,"
                        + "\"tipo\":\"RECEBIDO\",\"ocorrido_em\":\"2026-12-11T10:15:30Z\"}");
        assertThat(msg.payloadJson()).doesNotContain("<");
    }

    @Test
    void mensagemTemTopicoChaveEVersao() {
        var m = new MudancaCatalogo(7, 42, 1001, 555, TipoMudanca.ATUALIZADO, AGORA);

        MensagemOutbox msg = CodecMudancaCatalogo.codificar(m);

        assertThat(msg.topico()).isEqualTo("catalogo.mudancas").isEqualTo(CodecMudancaCatalogo.TOPICO);
        assertThat(msg.chave()).isEqualTo("42");
        assertThat(msg.versaoSchema()).isEqualTo(1);
        assertThat(msg.chaveIdempotencia()).isEqualTo(m.chaveIdempotencia());
        assertThat(msg.payloadJson()).contains("\"tipo\":\"ATUALIZADO\"");
    }
}
