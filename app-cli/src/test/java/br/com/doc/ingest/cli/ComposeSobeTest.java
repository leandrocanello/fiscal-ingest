package br.com.doc.ingest.cli;

import br.com.doc.ingest.certvault.GeradorCertificadoDeTeste;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * E4-S08: o compose real sobe (task {@code testCompose}, fora do {@code test}; inv. 14: homologação desligada,
 * nenhuma chamada externa). Usa o binário {@code docker compose} com projeto próprio e .env temporário sintético.
 */
@Tag("compose")
class ComposeSobeTest {

    private static final String CNPJ = "11222333000181";
    private static final String SENHA_PFX = "pfx-sintetica-" + UUID.randomUUID();
    private static final String SENHA_DONO = "dono-" + UUID.randomUUID();
    private static final String SENHA_WORKER = "worker-" + UUID.randomUUID();
    private static final String S3_SEGREDO = "s3-" + UUID.randomUUID();

    private static Path raiz;
    private static Path env;
    private static String projeto;
    private static Path dir;

    @TempDir
    static Path tmp;

    @BeforeAll
    static void subir() throws Exception {
        assumeTrue(temDockerCompose(), "plugin `docker compose` ausente: teste não executado (ver PARA-VOCE)");
        raiz = Path.of(System.getProperty("compose.raiz", ".")).toAbsolutePath().normalize();
        projeto = "fiscalcomposetest" + Long.toHexString(System.nanoTime());
        byte[] kek = new byte[32];
        new SecureRandom().nextBytes(kek);
        dir = tmp.resolve("dados");
        Files.createDirectories(dir);
        env = tmp.resolve("teste.env");
        Files.writeString(env, String.join("\n",
                "FISCAL_POSTGRES_DONO_USUARIO=dono",
                "FISCAL_POSTGRES_DONO_SENHA=" + SENHA_DONO,
                "FISCAL_POSTGRES_USUARIO=fiscal_worker",
                "FISCAL_POSTGRES_SENHA=" + SENHA_WORKER,
                "FISCAL_S3_BUCKET=fiscal-teste",
                "FISCAL_S3_ACCESS_KEY=chave-teste",
                "FISCAL_S3_SECRET_KEY=" + S3_SEGREDO,
                "FISCAL_COFRE_KEK_ID=teste-1",
                "FISCAL_COFRE_KEK_BASE64=" + Base64.getEncoder().encodeToString(kek),
                "FISCAL_NFE_HOMOLOGACAO_LIGADO=false",
                "FISCAL_NFE_HOMOLOGACAO_DISTRIBUICAO_URL=",
                "FISCAL_CLI_PFX_SENHA=" + SENHA_PFX, ""));
        var gerador = new GeradorCertificadoDeTeste(Instant.now().minus(Duration.ofDays(30)),
                Instant.now().plus(Duration.ofDays(300)));
        Files.write(dir.resolve("c.pfx"), gerador.pfxModerno(gerador.titular(CNPJ), SENHA_PFX.toCharArray()));
        byte[] raizDer = gerador.raiz().getEncoded();
        Files.write(dir.resolve("raiz.cer"), raizDer);
        Files.writeString(dir.resolve("indice.txt"), "raiz.cer " + HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(raizDer)) + "\n");
        // o usuário não-root do container (uid 10001) precisa ler o diretório montado
        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwxr-xr-x"));
        try (var arquivos = Files.list(dir)) {
            for (Path p : arquivos.toList()) {
                Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rw-r--r--"));
            }
        }
    }

    private static boolean temDockerCompose() {
        try {
            Process p = new ProcessBuilder("docker", "compose", "version").redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            return p.waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    @AfterAll
    static void derrubar() throws Exception {
        if (env != null && temDockerCompose()) {
            compose(Duration.ofMinutes(3), "down", "-v", "--remove-orphans");
        }
    }

    private record Resultado(int codigo, String saida) {
    }

    private static Resultado compose(Duration limite, String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of("docker", "compose", "-p", projeto, "--project-directory",
                raiz.toString(), "-f", raiz.resolve("docker-compose.yml").toString(), "--env-file", env.toString(),
                "--profile", "cli"));
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String saida = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!p.waitFor(limite.toSeconds(), TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IOException("docker compose excedeu o tempo: " + args[0]);
        }
        return new Resultado(p.exitValue(), saida);
    }

    private static long cli(String... argsCli) throws Exception {
        List<String> a = new ArrayList<>(List.of("run", "--rm", "-T", "-v", dir + ":/dados:ro",
                "-e", "FISCAL_TRUSTSTORE=/dados", "cli"));
        a.addAll(List.of(argsCli));
        Resultado r = compose(Duration.ofMinutes(2), a.toArray(String[]::new));
        assertThat(r.codigo()).as(r.saida()).isZero();
        String ultima = r.saida().lines().map(String::strip).filter(l -> !l.isEmpty()).reduce((x, y) -> y)
                .orElse("");
        return ultima.matches("\\d+") ? Long.parseLong(ultima) : -1;
    }

    @Test
    void sobePreparaCadastraEWorkerFicaUp() throws Exception {
        Resultado up = compose(Duration.ofMinutes(8), "up", "-d", "--build", "--wait", "--wait-timeout", "300",
                "postgres", "seaweedfs", "worker");
        assertThat(up.codigo()).as(up.saida()).isZero();

        Resultado preparar = compose(Duration.ofMinutes(1), "ps", "-a", "--format", "{{.Service}} {{.ExitCode}} {{.State}}",
                "preparar");
        assertThat(preparar.saida()).contains("preparar 0 exited");
        Resultado worker = compose(Duration.ofMinutes(1), "ps", "--format", "{{.Service}} {{.Health}}", "worker");
        assertThat(worker.saida()).contains("worker healthy");

        long tenant = cli("tenant", "--nome", "Escritorio Compose");
        long empresa = cli("empresa", "--tenant", Long.toString(tenant), "--cnpj", CNPJ, "--razao-social",
                "Empresa Sintetica", "--tipo", "EMPRESA", "--ambiente", "HOMOLOGACAO");
        cli("consentimento", "--tenant", Long.toString(tenant), "--empresa", Long.toString(empresa),
                "--finalidade", "COLETA_DFE", "--evidencia", "contrato-sintetico", "--operador", "teste@local");
        cli("certificado", "--tenant", Long.toString(tenant), "--empresa", Long.toString(empresa), "--pfx",
                "/dados/c.pfx", "--operador", "teste@local");

        Resultado sql = compose(Duration.ofMinutes(1), "exec", "-T", "postgres", "psql", "-U", "dono", "-d", "fiscal",
                "-tAc", "select count(*) from estado_coleta where cnpj_consultado = '" + CNPJ
                        + "' and certificado_id is not null");
        assertThat(sql.saida().strip()).as(sql.saida()).isEqualTo("1");

        Resultado logs = compose(Duration.ofMinutes(1), "logs", "--no-color", "worker");
        assertThat(logs.saida()).doesNotContain(SENHA_PFX, SENHA_DONO, SENHA_WORKER, S3_SEGREDO)
                .doesNotContainIgnoringCase("nfe.fazenda.gov.br");
        // homologação desligada: nenhum ciclo pode ter usado adapter
        logs.saida().lines().filter(l -> l.contains("ResultadoColeta"))
                .forEach(l -> assertThat(l).contains("SemAdapter"));
    }
}
