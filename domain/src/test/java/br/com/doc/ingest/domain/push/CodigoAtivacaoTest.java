package br.com.doc.ingest.domain.push;

import br.com.doc.ingest.domain.blob.Sha256;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** Código de ativação de uso único do agente (DA-113): 16 caracteres Crockford base32 (80 bits). */
class CodigoAtivacaoTest {

    private final SecureRandom aleatorio = new SecureRandom();

    @Test
    void gerarDevolve16CaracteresCrockfordNoFormatoComHifens() {
        String codigo = new String(CodigoAtivacao.gerar(aleatorio).codigo());

        assertThat(codigo).matches("[0-9A-HJKMNP-TV-Z]{4}(-[0-9A-HJKMNP-TV-Z]{4}){3}");
    }

    @Test
    void doisCodigosGeradosSaoDiferentes() {
        assertThat(new String(CodigoAtivacao.gerar(aleatorio).codigo()))
                .isNotEqualTo(new String(CodigoAtivacao.gerar(aleatorio).codigo()));
    }

    @Test
    void normalizarAceitaMinusculasSemHifenEComEspacos() {
        Optional<CodigoAtivacao> semHifen = CodigoAtivacao.normalizar("abcd0123efgh4567".toCharArray());
        Optional<CodigoAtivacao> comEspacos = CodigoAtivacao.normalizar(" ABCD 0123-efgh 4567 ".toCharArray());

        assertThat(semHifen).isPresent();
        assertThat(comEspacos).isPresent();
        assertThat(new String(semHifen.get().codigo())).isEqualTo("ABCD-0123-EFGH-4567");
        assertThat(new String(comEspacos.get().codigo())).isEqualTo("ABCD-0123-EFGH-4567");
    }

    @Test
    void normalizarRecusaTamanhoErradoOuCaractereForaDoAlfabetoSemLancar() {
        assertThat(CodigoAtivacao.normalizar("ABCD-0123-EFGH-456".toCharArray())).isEmpty();
        assertThat(CodigoAtivacao.normalizar("ABCD-0123-EFGH-45678".toCharArray())).isEmpty();
        assertThat(CodigoAtivacao.normalizar("ABCD-0123-EFGH-456I".toCharArray())).isEmpty();
        assertThat(CodigoAtivacao.normalizar("ABCD-0123-EFGH-456L".toCharArray())).isEmpty();
        assertThat(CodigoAtivacao.normalizar("ABCD-0123-EFGH-456O".toCharArray())).isEmpty();
        assertThat(CodigoAtivacao.normalizar("ABCD-0123-EFGH-456U".toCharArray())).isEmpty();
        assertThat(CodigoAtivacao.normalizar("ABCD-0123-EFGH-456!".toCharArray())).isEmpty();
        assertThat(CodigoAtivacao.normalizar("ABCD-0123-EFGH-456é".toCharArray())).isEmpty();
        assertThat(CodigoAtivacao.normalizar(new char[0])).isEmpty();
        assertThat(CodigoAtivacao.normalizar(null)).isEmpty();
    }

    @Test
    void hashEOSha256HexDaFormaNormalizadaIgualParaMinusculasEMaiusculas() {
        CodigoAtivacao minusculo = CodigoAtivacao.normalizar("abcd-0123-efgh-4567".toCharArray()).orElseThrow();
        CodigoAtivacao maiusculo = CodigoAtivacao.normalizar("ABCD0123EFGH4567".toCharArray()).orElseThrow();

        String esperado = Sha256.hex("ABCD0123EFGH4567".getBytes(StandardCharsets.UTF_8));
        assertThat(minusculo.hash()).isEqualTo(esperado).matches("[0-9a-f]{64}");
        assertThat(maiusculo.hash()).isEqualTo(esperado);
    }

    @Test
    void hashDoCodigoGeradoBateComONormalizado() {
        CodigoAtivacao gerado = CodigoAtivacao.gerar(aleatorio);

        assertThat(CodigoAtivacao.normalizar(gerado.codigo()).orElseThrow().hash()).isEqualTo(gerado.hash());
    }

    @Test
    void toStringNaoExpoeOCodigo() {
        CodigoAtivacao c = CodigoAtivacao.normalizar("ABCD0123EFGH4567".toCharArray()).orElseThrow();

        assertThat(c.toString()).isEqualTo("CodigoAtivacao[***]").doesNotContain("ABCD");
    }

    @Test
    void codigoDevolveUmaCopia() {
        CodigoAtivacao c = CodigoAtivacao.normalizar("ABCD0123EFGH4567".toCharArray()).orElseThrow();

        char[] copia = c.codigo();
        java.util.Arrays.fill(copia, '0');

        assertThat(new String(c.codigo())).isEqualTo("ABCD-0123-EFGH-4567");
    }
}
