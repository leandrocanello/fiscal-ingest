package br.com.doc.ingest.worker.config;

import br.com.doc.ingest.worker.AplicacaoWorker;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Health check do worker (§20, DA-92): {@code /actuator/health} reflete Postgres e S3, não expõe detalhes
 * (nem URL, nem usuário, nem bucket) e é o único endpoint do actuator exposto. Porta aleatória, agendamento
 * desligado, SeaweedFS e Postgres de teste (inv. 14: nenhum endpoint real).
 */
@DisplayName("Health check do app-worker (E4-S07, DA-92)")
class HealthWorkerTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @Test
    @DisplayName("com Postgres e S3 no ar, /actuator/health responde 200 UP sem detalhes")
    void upSemDetalhes() throws Exception {
        Map<String, String> p = WorkerConfigSubidaTest.propriedadesBase();
        try (var ctx = subir(p)) {
            HttpResponse<String> r = get(ctx, "/actuator/health");

            assertThat(r.statusCode()).isEqualTo(200);
            assertThat(r.body()).contains("\"status\":\"UP\"");
            assertThat(r.body()).doesNotContain("components", "details", "postgres", "blobStore");
            assertNaoVaza(r.body(), p);
        }
    }

    @Test
    @DisplayName("bucket inexistente deixa o health DOWN (503) sem vazar endpoint nem bucket")
    void downQuandoOBucketNaoExiste() throws Exception {
        Map<String, String> p = WorkerConfigSubidaTest.propriedadesBase();
        p.put("fiscal.s3.bucket", "bucket-que-nao-existe-health");
        try (var ctx = subir(p)) {
            HttpResponse<String> r = get(ctx, "/actuator/health");

            assertThat(r.statusCode()).isEqualTo(503);
            assertThat(r.body()).contains("\"status\":\"DOWN\"");
            assertNaoVaza(r.body(), p);
        }
    }

    @Test
    @DisplayName("só o health fica exposto: /actuator/env e /actuator/configprops respondem 404")
    void soHealthExposto() throws Exception {
        try (var ctx = subir(WorkerConfigSubidaTest.propriedadesBase())) {
            assertThat(get(ctx, "/actuator/env").statusCode()).isEqualTo(404);
            assertThat(get(ctx, "/actuator/configprops").statusCode()).isEqualTo(404);
            assertThat(get(ctx, "/actuator/beans").statusCode()).isEqualTo(404);
        }
    }

    private static void assertNaoVaza(String corpo, Map<String, String> p) {
        assertThat(corpo).doesNotContain(p.get("fiscal.postgres.url"), p.get("fiscal.postgres.usuario"),
                p.get("fiscal.s3.endpoint"), p.get("fiscal.s3.bucket"), p.get("fiscal.s3.access-key"),
                "jdbc:", "http://");
    }

    private static ConfigurableApplicationContext subir(Map<String, String> propriedades) {
        List<String> args = new ArrayList<>();
        propriedades.forEach((k, v) -> args.add("--" + k + "=" + v));
        args.add("--server.port=0");
        return new SpringApplicationBuilder(AplicacaoWorker.class).run(args.toArray(String[]::new));
    }

    private static HttpResponse<String> get(ConfigurableApplicationContext ctx, String caminho) throws Exception {
        int porta = ((WebServerApplicationContext) ctx).getWebServer().getPort();
        return HTTP.send(HttpRequest.newBuilder(URI.create("http://localhost:" + porta + caminho)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
