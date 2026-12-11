package br.com.doc.ingest.cli;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** E4-S08: o {@code main} liga os subcomandos a partir das variáveis de ambiente (sem segredo na saída, inv. 13). */
class ComposicaoCliTest {

    private final ByteArrayOutputStream bufSaida = new ByteArrayOutputStream();
    private final ByteArrayOutputStream bufErro = new ByteArrayOutputStream();

    @Test
    void registraTodosOsSubcomandosDeCadastro() {
        var comandos = Composicao.comandos(Map.of(), new PrintStream(bufSaida), new PrintStream(bufErro));

        assertThat(comandos.keySet()).containsExactlyInAnyOrderElementsOf(Argumentos.subcomandos());
    }

    @Test
    void semVariaveisDeBancoFalhaComSaida1NomeandoAVariavelSemValor() {
        var cli = new ClienteCli(Composicao.comandos(Map.of("FISCAL_POSTGRES_SENHA", "segredo-xyz"),
                new PrintStream(bufSaida), new PrintStream(bufErro)), new PrintStream(bufSaida),
                new PrintStream(bufErro));

        int codigo = cli.executar("tenant", "--nome", "X");

        assertThat(codigo).isEqualTo(1);
        assertThat(bufErro.toString()).contains("FISCAL_POSTGRES_URL").doesNotContain("segredo-xyz");
    }

    @Test
    void raizesIcpPadraoVemDoClasspath() {
        assertThat(RaizesIcp.carregar(Map.of())).isNotEmpty();
    }

    @Test
    void truststoreInexistenteFalhaSemEcoarOConteudo() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> RaizesIcp.carregar(Map.of("FISCAL_TRUSTSTORE", "/nao/existe")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("FISCAL_TRUSTSTORE");
    }
}
