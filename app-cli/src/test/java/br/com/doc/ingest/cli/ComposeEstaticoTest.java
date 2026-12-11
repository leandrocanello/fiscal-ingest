package br.com.doc.ingest.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Confere o compose sem subir nada (E4-S08): tags fixas, sem segredo literal, dependências, inv. 13 e 14. */
class ComposeEstaticoTest {

    private static final Path RAIZ = Path.of("..");
    private static final Pattern VARIAVEL = Pattern.compile("(?<!\\$)\\$\\{([A-Z0-9_]+)(:?[?-][^}]*)?}");
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());

    private static JsonNode compose() throws IOException {
        return YAML.readTree(Files.readString(RAIZ.resolve("docker-compose.yml")));
    }

    private static String texto() throws IOException {
        return Files.readString(RAIZ.resolve("docker-compose.yml"));
    }

    @Test
    void imagensComTagFixaEIguaisAsDosTestes() throws IOException {
        JsonNode servicos = compose().get("services");
        List<String> imagens = new ArrayList<>();
        servicos.forEach(s -> {
            if (s.has("image")) {
                imagens.add(s.get("image").asText());
            }
        });
        assertThat(imagens).contains("postgres:17-alpine", "chrislusf/seaweedfs:4.53");
        assertThat(imagens).allSatisfy(i -> {
            assertThat(i).contains(":");
            assertThat(i).doesNotEndWith(":latest");
        });
        for (String dockerfile : List.of("app-worker/Dockerfile", "app-cli/Dockerfile")) {
            String conteudo = Files.readString(RAIZ.resolve(dockerfile));
            assertThat(conteudo).contains("FROM eclipse-temurin:21-jre-");
            assertThat(conteudo).doesNotContain(":latest").contains("USER ");
        }
    }

    @Test
    void segredosSoPorVariavelObrigatoria() throws IOException {
        Pattern segredo = Pattern.compile("(?i)(SENHA|PASSWORD|SECRET|ACCESS_KEY|KEK_BASE64)");
        for (String linha : texto().split("\n")) {
            String t = linha.strip();
            if (t.startsWith("#") || !t.contains("=") && !t.contains(": ")) {
                continue;
            }
            Matcher m = Pattern.compile("^-?\\s*([A-Z0-9_]+)[=:]\\s*(.+)$").matcher(t);
            if (m.find() && segredo.matcher(m.group(1)).find()) {
                assertThat(m.group(2)).as(linha).startsWith("${").matches(".*(:\\?[^}]*|:-)}");
            }
        }
        // o s3.json gerado no entrypoint também só usa variáveis
        assertThat(texto()).doesNotContain("chave-so-de-teste").doesNotContain("segredo-so-de-teste");
    }

    @Test
    void workerComHealthcheckEDependencias() throws IOException {
        JsonNode worker = compose().get("services").get("worker");
        assertThat(worker.get("healthcheck").toString()).contains("/actuator/health");
        JsonNode dep = worker.get("depends_on");
        assertThat(dep.get("preparar").get("condition").asText()).isEqualTo("service_completed_successfully");
        assertThat(dep.get("postgres").get("condition").asText()).isEqualTo("service_healthy");
        assertThat(dep.get("seaweedfs").get("condition").asText()).isEqualTo("service_healthy");
    }

    @Test
    void semUrlDoAnEProducaoDesligada() throws IOException {
        String t = texto();
        assertThat(t).doesNotContain("fazenda.gov.br").doesNotContain(".asmx").doesNotContain("?wsdl");
        assertThat(t).doesNotContain("FISCAL_NFE_PRODUCAO_DISTRIBUICAO_URL");
        Matcher m = Pattern.compile("FISCAL_NFE_PRODUCAO_LIGADO[=:]\\s*(\\S+)").matcher(t);
        while (m.find()) {
            assertThat(m.group(1)).isEqualTo("\"false\"".equals(m.group(1)) ? "\"false\"" : "false");
        }
    }

    @Test
    void todaVariavelDoComposeExisteNoEnvExample() throws IOException {
        Set<String> citadas = new TreeSet<>();
        Matcher m = VARIAVEL.matcher(texto());
        while (m.find()) {
            citadas.add(m.group(1));
        }
        assertThat(citadas).isNotEmpty();
        String exemplo = Files.readString(RAIZ.resolve(".env.example"));
        Set<String> definidas = new TreeSet<>();
        for (String linha : exemplo.split("\n")) {
            if (!linha.startsWith("#") && linha.contains("=")) {
                definidas.add(linha.substring(0, linha.indexOf('=')).strip());
                String valor = linha.substring(linha.indexOf('=') + 1).strip();
                assertThat(valor).as(linha).matches("(|<[^>]*>|false|true|[a-z0-9.:/_-]+)");
            }
        }
        assertThat(definidas).containsAll(citadas);
    }

    @Test
    void gitignoreCobreEnv() throws IOException {
        List<String> linhas = Files.readAllLines(RAIZ.resolve(".gitignore")).stream().map(String::strip).toList();
        assertThat(linhas).contains(".env");
    }
}
