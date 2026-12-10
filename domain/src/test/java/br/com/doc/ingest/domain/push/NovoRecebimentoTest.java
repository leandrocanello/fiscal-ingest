package br.com.doc.ingest.domain.push;

import br.com.doc.ingest.domain.blob.BlobRef;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NovoRecebimentoTest {

    private static final BlobRef BLOB = new BlobRef("raw/push/1/2026/12/10/" + "a".repeat(64) + ".bin", "a".repeat(64));
    private static final Instant AGORA = Instant.parse("2026-12-10T12:00:00Z");

    @Test
    void agenteIdSoNoCanalAgente() {
        assertThatThrownBy(() -> new NovoRecebimento(1, CanalRecebimento.AGENTE, null, BLOB, 1, null, null, AGORA))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NovoRecebimento(1, CanalRecebimento.UPLOAD, 7L, BLOB, 1, null, null, AGORA))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new NovoRecebimento(1, CanalRecebimento.UPLOAD, null, BLOB, 1, null, null, AGORA).agenteId()).isNull();
    }

    @Test
    void recusaTenantInvalidoTamanhoNegativoETextosLongos() {
        assertThatThrownBy(() -> new NovoRecebimento(0, CanalRecebimento.AGENTE, 7L, BLOB, 1, null, null, AGORA))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NovoRecebimento(1, CanalRecebimento.AGENTE, 7L, BLOB, -1, null, null, AGORA))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NovoRecebimento(1, CanalRecebimento.AGENTE, 7L, BLOB, 1, "n".repeat(256), null, AGORA))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NovoRecebimento(1, CanalRecebimento.AGENTE, 7L, BLOB, 1, null, "c".repeat(1025), AGORA))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void toStringNaoMostraNomeNemCaminho() {
        var pedido = new NovoRecebimento(1, CanalRecebimento.AGENTE, 7L, BLOB, 1,
                "nota-joao.xml", "C:\\Users\\joao.silva\\xml", AGORA);

        assertThat(pedido.toString()).doesNotContain("joao").contains("AGENTE");
    }
}
