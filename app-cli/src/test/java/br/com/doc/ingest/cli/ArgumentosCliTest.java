package br.com.doc.ingest.cli;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ArgumentosCliTest {

    private final ByteArrayOutputStream saida = new ByteArrayOutputStream();
    private final ByteArrayOutputStream erro = new ByteArrayOutputStream();
    private final List<Argumentos> recebidos = new ArrayList<>();

    private int executar(String... args) {
        Comando registra = argumentos -> {
            recebidos.add(argumentos);
            return 0;
        };
        var cli = new ClienteCli(
                java.util.Map.of(
                        "tenant", registra, "empresa", registra, "consentimento", registra,
                        "certificado", registra, "preparar", registra),
                new PrintStream(saida, true, StandardCharsets.UTF_8),
                new PrintStream(erro, true, StandardCharsets.UTF_8));
        return cli.executar(args);
    }

    @Test
    void subcomandoDesconhecidoSaiCom2EImprimeUso() {
        assertThat(executar("inexistente")).isEqualTo(2);
        assertThat(erro.toString(StandardCharsets.UTF_8)).contains("Uso:").contains("tenant");
    }

    @Test
    void semArgumentosSaiCom2() {
        assertThat(executar()).isEqualTo(2);
    }

    @Test
    void ajudaSaiCom0EImprimeUso() {
        assertThat(executar("ajuda")).isZero();
        assertThat(saida.toString(StandardCharsets.UTF_8)).contains("Uso:");
    }

    @Test
    void opcaoObrigatoriaFaltandoSaiCom2() {
        assertThat(executar("tenant")).isEqualTo(2);
        assertThat(erro.toString(StandardCharsets.UTF_8)).contains("--nome");
        assertThat(recebidos).isEmpty();
    }

    @Test
    void opcoesObrigatoriasPorSubcomando() {
        assertThat(Argumentos.obrigatorias("empresa"))
                .containsExactlyInAnyOrder("tenant", "cnpj", "razao-social", "tipo", "ambiente");
        assertThat(Argumentos.obrigatorias("consentimento"))
                .containsExactlyInAnyOrder("tenant", "empresa", "finalidade", "evidencia", "operador");
        assertThat(Argumentos.obrigatorias("certificado"))
                .containsExactlyInAnyOrder("tenant", "empresa", "pfx", "operador");
        assertThat(Argumentos.obrigatorias("preparar")).isEmpty();
    }

    @Test
    void parseiaChaveValorEEntregaAoComando() {
        assertThat(executar("tenant", "--nome", "Escritório X")).isZero();
        assertThat(recebidos).hasSize(1);
        assertThat(recebidos.get(0).valor("nome")).contains("Escritório X");
        assertThat(recebidos.get(0).valor("outro")).isEmpty();
    }

    @Test
    void opcaoSemValorOuSemPrefixoSaiCom2() {
        assertThat(executar("tenant", "--nome")).isEqualTo(2);
        assertThat(executar("tenant", "nome", "X")).isEqualTo(2);
    }

    @Test
    void senhaNoArgvERecusada() {
        assertThat(executar("certificado", "--tenant", "1", "--empresa", "1", "--pfx", "a.pfx",
                "--operador", "x", "--senha", "segredo")).isEqualTo(2);
        assertThat(erro.toString(StandardCharsets.UTF_8)).doesNotContain("segredo");
        assertThat(recebidos).isEmpty();
    }
}
