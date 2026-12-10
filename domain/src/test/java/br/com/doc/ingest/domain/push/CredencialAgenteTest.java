package br.com.doc.ingest.domain.push;

import br.com.doc.ingest.domain.blob.Sha256;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Token opaco do agente (DA-70): 32 bytes aleatórios em base64url com prefixo {@code fia_}, guardado só como hash. */
class CredencialAgenteTest {

    private final SecureRandom aleatorio = new SecureRandom();

    @Test
    void tokenTemPrefixoE32BytesEmBase64Url() {
        char[] token = CredencialAgente.gerar(aleatorio).token();

        String s = new String(token);
        assertThat(s).startsWith("fia_").matches("fia_[A-Za-z0-9_-]{43}");
        assertThat(Base64.getUrlDecoder().decode(s.substring(4))).hasSize(32);
    }

    @Test
    void hashEOSha256HexDoToken() {
        CredencialAgente c = CredencialAgente.gerar(aleatorio);

        String esperado = Sha256.hex(new String(c.token()).getBytes(StandardCharsets.UTF_8));
        assertThat(c.hash()).isEqualTo(esperado).matches("[0-9a-f]{64}");
        assertThat(CredencialAgente.hashDe(c.token())).isEqualTo(esperado);
    }

    @Test
    void doisTokensGeradosSaoDiferentes() {
        assertThat(new String(CredencialAgente.gerar(aleatorio).token()))
                .isNotEqualTo(new String(CredencialAgente.gerar(aleatorio).token()));
    }

    @Test
    void tokenDevolvidoECopia() {
        CredencialAgente c = CredencialAgente.gerar(aleatorio);
        char[] primeiro = c.token();
        java.util.Arrays.fill(primeiro, '\0');

        assertThat(new String(c.token())).startsWith("fia_");
    }

    @Test
    void toStringNaoMostraOToken() {
        CredencialAgente c = CredencialAgente.gerar(aleatorio);
        String token = new String(c.token());

        assertThat(c.toString()).doesNotContain(token).doesNotContain(token.substring(4, 20));
    }

    @Test
    void hashDeTokenNuloOuVazioERecusado() {
        assertThatThrownBy(() -> CredencialAgente.hashDe(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CredencialAgente.hashDe(new char[0])).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void origemDoCanalAgenteExigeAgente() {
        assertThat(OrigemAutenticada.agente(1, 2)).isEqualTo(new OrigemAutenticada(1, CanalRecebimento.AGENTE, 2L));
        assertThatThrownBy(() -> new OrigemAutenticada(1, CanalRecebimento.AGENTE, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OrigemAutenticada(1, CanalRecebimento.UPLOAD, 2L))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
