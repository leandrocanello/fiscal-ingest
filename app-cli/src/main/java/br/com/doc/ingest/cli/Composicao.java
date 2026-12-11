package br.com.doc.ingest.cli;

import br.com.doc.ingest.certvault.ConfiancaIcp;
import br.com.doc.ingest.certvault.KekLocal;
import br.com.doc.ingest.infra.blob.S3BlobStore;
import br.com.doc.ingest.infra.blob.FabricaClienteS3;
import br.com.doc.ingest.infra.blob.S3Config;
import org.postgresql.ds.PGSimpleDataSource;

import javax.sql.DataSource;
import java.io.PrintStream;
import java.net.URI;
import java.time.Clock;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Raiz de composição da CLI: liga os subcomandos às variáveis de ambiente (DA-97, DA-101). Tudo é lazy: só o
 * subcomando executado lê as variáveis dele. Variável ausente → saída 1 nomeando-a, nunca o valor (inv. 13).
 */
final class Composicao {

    private Composicao() {
    }

    /** Variável obrigatória ausente ou inválida; a mensagem nomeia a variável. */
    private static final class ConfiguracaoInvalida extends RuntimeException {
        ConfiguracaoInvalida(String mensagem) {
            super(mensagem);
        }
    }

    static Map<String, Comando> comandos(Map<String, String> env, PrintStream saida, PrintStream erro) {
        Clock relogio = Clock.systemUTC();
        return Map.of(
                "preparar", protegido(erro, a -> new ComandoPreparar(
                        () -> new PrepararBanco(dono(env), obrigatoria(env, "FISCAL_POSTGRES_USUARIO"),
                                obrigatoria(env, "FISCAL_POSTGRES_SENHA").toCharArray(), saida, erro),
                        () -> new PrepararBucket(s3(env), saida, erro), saida).executar(a)),
                "tenant", protegido(erro, a -> new ComandoTenant(dono(env), saida, erro).executar(a)),
                "empresa", protegido(erro, a -> new ComandoEmpresa(dono(env), saida, erro).executar(a)),
                "consentimento", protegido(erro,
                        a -> new ComandoConsentimento(dono(env), relogio, saida, erro).executar(a)),
                "certificado", protegido(erro, a -> new ComandoCertificado(dono(env),
                        new ConfiancaIcp(RaizesIcp.carregar(env), List.of()), kek(env),
                        new S3BlobStore(FabricaClienteS3.criar(s3(env)), obrigatoria(env, "FISCAL_S3_BUCKET")),
                        relogio, () -> senhaDoPfx(env), saida, erro).executar(a)));
    }

    private static Comando protegido(PrintStream erro, Comando comando) {
        return a -> {
            try {
                return comando.executar(a);
            } catch (ConfiguracaoInvalida | IllegalStateException e) {
                erro.println(e.getMessage());
                return 1;
            }
        };
    }

    private static String obrigatoria(Map<String, String> env, String nome) {
        String v = env.get(nome);
        if (v == null || v.isBlank()) {
            throw new ConfiguracaoInvalida("Variável de ambiente obrigatória ausente: " + nome);
        }
        return v;
    }

    private static DataSource dono(Map<String, String> env) {
        var ds = new PGSimpleDataSource();
        ds.setUrl(obrigatoria(env, "FISCAL_POSTGRES_URL"));
        ds.setUser(obrigatoria(env, "FISCAL_POSTGRES_DONO_USUARIO"));
        ds.setPassword(obrigatoria(env, "FISCAL_POSTGRES_DONO_SENHA"));
        return ds;
    }

    private static S3Config s3(Map<String, String> env) {
        try {
            return new S3Config(URI.create(obrigatoria(env, "FISCAL_S3_ENDPOINT")),
                    env.getOrDefault("FISCAL_S3_REGIAO", "us-east-1"), obrigatoria(env, "FISCAL_S3_BUCKET"),
                    obrigatoria(env, "FISCAL_S3_ACCESS_KEY"),
                    obrigatoria(env, "FISCAL_S3_SECRET_KEY").toCharArray(), null, null);
        } catch (IllegalArgumentException e) {
            throw new ConfiguracaoInvalida("Configuração S3 inválida (FISCAL_S3_*)");
        }
    }

    private static KekLocal kek(Map<String, String> env) {
        String id = obrigatoria(env, "FISCAL_COFRE_KEK_ID").strip();
        byte[] chave;
        try {
            chave = Base64.getDecoder().decode(obrigatoria(env, "FISCAL_COFRE_KEK_BASE64").strip());
        } catch (IllegalArgumentException e) {
            throw new ConfiguracaoInvalida("FISCAL_COFRE_KEK_BASE64 não é base64 válido");
        }
        try {
            if (chave.length != 32) {
                throw new ConfiguracaoInvalida("FISCAL_COFRE_KEK_BASE64 deve ter 32 bytes decodificados");
            }
            return new KekLocal(id, Map.of(id, chave));
        } finally {
            Arrays.fill(chave, (byte) 0);
        }
    }

    /** Senha do .pfx: variável {@code FISCAL_CLI_PFX_SENHA} ou console; nunca o argv (DA-99). */
    private static char[] senhaDoPfx(Map<String, String> env) {
        String v = env.get("FISCAL_CLI_PFX_SENHA");
        if (v != null && !v.isEmpty()) {
            return v.toCharArray();
        }
        var console = System.console();
        return console == null ? null : console.readPassword("Senha do .pfx: ");
    }
}
